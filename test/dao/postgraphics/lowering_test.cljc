(ns dao.postgraphics.lowering-test
  "JVM-only lowering tests (CLJS lowering tests live in web/gpu_test.cljs)."
  (:require
    [clojure.test :refer [deftest is]]
    [dao.gui.foreign-surface :as foreign]
    [dao.host.bytes :as bytes]
    [dao.postgraphics.font :as font]
    [dao.postgraphics.lowering :as lower]
    [dao.postgraphics.math :as m]
    [dao.postgraphics.validation :as v]))


(defn- approx=
  [a b]
  (< (m/mabs (- (double a) (double b))) 1.0e-6))


(defn- approx-vec=
  [a b]
  (and (= (count a) (count b)) (every? true? (map approx= a b))))


;; ---------------------------------------------------------------------------
;; validate-frame!
;; ---------------------------------------------------------------------------

(deftest accepts-valid-empty-frame (is (vector? (lower/validate-frame! []))))


(deftest rejects-non-vector-frame
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! "not-a-frame"))))


(deftest rejects-op-without-kind
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! [{}]))))


(deftest rejects-non-map-op
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! [42]))))


(deftest accepts-clear-with-valid-color
  (is (vector? (lower/validate-frame! [{:op/kind :frame/clear,
                                        :color [0.1 0.2 0.3 0.4]}]))))


(deftest rejects-clear-with-bad-color
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! [{:op/kind :frame/clear,
                                 :color [2 0 0 1]}]))))


(deftest accepts-transform-push-pop
  (is (vector? (lower/validate-frame! [{:op/kind :transform/push,
                                        :translate [1 2 3]}
                                       {:op/kind :transform/pop}]))))


(deftest rejects-transform-pop-without-push
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! [{:op/kind :transform/pop}]))))


(deftest rejects-stray-transform
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! [{:op/kind :transform/push,
                                 :translate [1 2 3]}]))))


(deftest accepts-clip-push-pop
  (is (vector? (lower/validate-frame! [{:op/kind :clip/push-rect,
                                        :rect [0 0 10 10]}
                                       {:op/kind :clip/pop}]))))


(deftest rejects-clip-pop-without-push
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! [{:op/kind :clip/pop}]))))


(deftest accepts-camera-perspective
  (is (vector? (lower/validate-frame! [{:op/kind :camera3d/set,
                                        :camera3d/projection :perspective,
                                        :camera3d/fov 45.0,
                                        :camera3d/near 0.1,
                                        :camera3d/far 10.0}]))))


(deftest accepts-mesh-draw
  (is (vector? (lower/validate-frame! [{:op/kind :camera3d/set,
                                        :camera3d/projection :perspective,
                                        :camera3d/fov 45.0,
                                        :camera3d/near 0.1,
                                        :camera3d/far 10.0}
                                       {:op/kind :draw3d/mesh,
                                        :vertices [[0 0 0] [1 0 0] [0 1 0]],
                                        :indices [[0 1 2]],
                                        :fill [1 1 1 1]}]))))


;; ---------------------------------------------------------------------------
;; validate-frame! with options
;; ---------------------------------------------------------------------------

(deftest rejects-target-push-when-not-supported
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! [{:op/kind :target/push,
                                 :target/id :shadow,
                                 :target/width 64 :target/height 64}]))))


(deftest accepts-target-push-when-supported
  (is (vector? (lower/validate-frame! [{:op/kind :target/push,
                                        :target/id :shadow,
                                        :target/width 64 :target/height 64}
                                       {:op/kind :target/pop}]
                                      {:supports-render-targets? true}))))


(deftest rejects-draw-image-when-not-supported
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! [{:op/kind :draw/image,
                                 :image/source "anything",
                                 :rect [0 0 10 10]}]
                               {:supports-image? false}))))


(deftest accepts-draw-image-when-supported
  (is (vector? (lower/validate-frame! [{:op/kind :draw/image,
                                        :image/source "anything",
                                        :rect [0 0 10 10]}]
                                      {:supports-image? true}))))


(deftest texture-source-valid-hook-is-called
  (let [calls (atom [])]
    (is (vector? (lower/validate-frame!
                   [{:op/kind :camera3d/set,
                     :camera3d/projection :perspective,
                     :camera3d/fov 45.0,
                     :camera3d/near 0.1,
                     :camera3d/far 10.0}
                    {:op/kind :draw3d/mesh,
                     :vertices [[0 0 0] [1 0 0] [0 1 0]],
                     :indices [[0 1 2]],
                     :fill [1 1 1 1],
                     :uvs [[0 0] [1 0] [0 1]],
                     :texture/source "my-texture"}]
                   {:texture-source-valid?
                    (fn [s] (swap! calls conj s) true)})))
    (is (= ["my-texture"] @calls))))


(deftest texture-source-valid-rejects-invalid-source
  (is (thrown? #?(:clj Exception
                  :cljs js/Error
                  :cljd Object)
        (lower/validate-frame! [{:op/kind :camera3d/set,
                                 :camera3d/projection :perspective,
                                 :camera3d/fov 45.0,
                                 :camera3d/near 0.1,
                                 :camera3d/far 10.0}
                                {:op/kind :draw3d/mesh,
                                 :vertices [[0 0 0] [1 0 0] [0 1 0]],
                                 :indices [[0 1 2]],
                                 :fill [1 1 1 1],
                                 :uvs [[0 0] [1 0] [0 1]],
                                 :texture/source :bad-texture}]
                               {:texture-source-valid? (constantly
                                                         false)}))))


;; ---------------------------------------------------------------------------
;; lower-frame shape
;; ---------------------------------------------------------------------------

(deftest lower-frame-produces-canonical-shape
  (let [result (lower/lower-frame [{:op/kind :frame/clear, :color [0 0 0 1]}
                                   {:op/kind :camera3d/set,
                                    :camera3d/projection :perspective,
                                    :camera3d/fov 45.0,
                                    :camera3d/near 0.1,
                                    :camera3d/far 10.0}
                                   {:op/kind :draw3d/mesh,
                                    :vertices [[0 0 0] [1 0 0] [0 1 0]],
                                    :indices [[0 1 2]],
                                    :fill [1 1 1 1]}]
                                  {:viewport-width 100, :viewport-height 50})]
    (is (map? result))
    (is (contains? result :viewport))
    (is (contains? result :passes))
    (is (contains? result :target-registry))
    (is (vector? (:passes result)))
    (is (pos? (count (:passes result))))
    (is (= :default (:target (first (:passes result)))))))


(deftest lower-frame-clears-and-camera-reset
  (let [result (lower/lower-frame [{:op/kind :camera3d/set,
                                    :camera3d/projection :perspective,
                                    :camera3d/fov 45.0,
                                    :camera3d/near 0.1,
                                    :camera3d/far 10.0}]
                                  {:viewport-width 100, :viewport-height 50})
        _ (is (empty? (get-in result [:passes 0 :draws])))]
    (is (= :clear (get-in result [:passes 0 :depth :load])))))


(deftest lower-frame-3d-draw-has-mvp-and-model-m
  (let [result (lower/lower-frame [{:op/kind :camera3d/set,
                                    :camera3d/projection :perspective,
                                    :camera3d/fov 45.0,
                                    :camera3d/near 0.1,
                                    :camera3d/far 10.0}
                                   {:op/kind :draw3d/mesh,
                                    :vertices [[0 0 0] [1 0 0] [0 1 0]],
                                    :indices [[0 1 2]],
                                    :fill [1 1 1 1]}]
                                  {:viewport-width 100, :viewport-height 50})
        draws (get-in result [:passes 0 :draws])
        mesh-draw (first draws)]
    (is (= :mesh-3d (:pipeline mesh-draw)))
    (is (vector? (:mvp mesh-draw)))
    (is (= 16 (count (:mvp mesh-draw))))
    (is (vector? (:model-m mesh-draw)))
    (is (= 16 (count (:model-m mesh-draw))))))


(deftest lower-frame-with-render-targets-produces-multiple-passes
  (let [result (lower/lower-frame [{:op/kind :target/push,
                                    :target/id :shadow,
                                    :target/width 64 :target/height 64,
                                    :target/format :rgba8}
                                   {:op/kind :frame/clear, :color [0 0 0 1]}
                                   {:op/kind :target/pop}
                                   {:op/kind :draw/image,
                                    :image/source :shadow,
                                    :rect [0 0 16 16]}]
                                  {:viewport-width 128,
                                   :viewport-height 128,
                                   :supports-render-targets? true,
                                   :supports-image? true})]
    (is (= [:shadow :default] (mapv :target (:passes result))))
    (is (contains? (:target-registry result) :shadow))
    (is (= 64 (get-in result [:target-registry :shadow :width])))
    (is (= :clear (get-in result [:passes 0 :color :load])))))


(deftest lower-frame-2d-rect
  (let [result (lower/lower-frame [{:op/kind :draw/fill-rect,
                                    :rect [10 20 30 40],
                                    :color [1 0 0 1]}]
                                  {:viewport-width 200, :viewport-height 100})
        draw (first (get-in result [:passes 0 :draws]))]
    (is (= :draw-2d (:pipeline draw)))
    (is (vector? (:model-m draw)))
    (is (= 16 (count (:model-m draw))))))


(deftest lower-frame-clip-rect
  (let [result
        (lower/lower-frame
          [{:op/kind :transform/push, :translate [5 10]}
           {:op/kind :clip/push-rect, :rect [10 20 30 40]}
           {:op/kind :draw/fill-rect, :rect [0 0 10 10], :color [1 1 1 1]}
           {:op/kind :clip/pop} {:op/kind :transform/pop}]
          {:viewport-width 200, :viewport-height 100})
        draw (first (get-in result [:passes 0 :draws]))]
    (is (approx-vec= [15.0 30.0 30.0 40.0] (first (:clips draw))))))


(deftest lower-frame-text
  (let [result (lower/lower-frame [{:op/kind :draw/text,
                                    :text "hello",
                                    :position [5 6],
                                    :font-size 12,
                                    :align :start,
                                    :color [0 0 0 1]}]
                                  {:viewport-width 200, :viewport-height 100})
        draw (first (get-in result [:passes 0 :draws]))]
    (is (= :text (:pipeline draw)))
    (is (approx= 5.0 (:screen-x draw)))
    (is (approx= 94.0 (:screen-y draw)))))


;; ---------------------------------------------------------------------------
;; v8-2 4x MSAA targets + hardware resolve
;; ---------------------------------------------------------------------------

(def msaa-opts
  {:supports-render-targets? true :supports-image? true
   :viewport-width 128 :viewport-height 128})


(defn- msaa-frame
  "Frame-local single-sample :hdr pushed and popped, then a 4x :scene-msaa
   target resolving into it on pop, then downstream sampling of :hdr."
  []
  [{:op/kind :target/push :target/id :hdr :target/width 64 :target/height 48
    :target/format :rgba8}
   {:op/kind :target/pop}
   {:op/kind :target/push :target/id :scene-msaa :target/width 64 :target/height 48
    :target/format :rgba8 :target/sample-count 4 :target/resolve-to :hdr
    :target/clear [0 0 0 1]}
   {:op/kind :draw/fill-rect :rect [0 0 8 8] :color [1 0 0 1]}
   {:op/kind :target/pop}
   {:op/kind :draw/image :image/source :hdr :rect [0 0 16 16]}])


(defn- msaa-reason
  ([frame] (msaa-reason frame msaa-opts))
  ([frame opts]
   (try (lower/lower-frame frame opts) nil
        (catch #?(:cljd Object :clj Exception :cljs :default) e
          (:dao.postgraphics/reason (ex-data e))))))


(deftest msaa-push-pop-records-resolve-and-pass-sample-counts
  (let [result (lower/lower-frame (msaa-frame) msaa-opts)]
    (is (= [:hdr :scene-msaa :default] (mapv :target (:passes result))))
    (is (= [1 4 1] (mapv :sample-count (:passes result))))
    (is (= [:hdr] (keep :resolve-to (:passes result))))
    (is (= 4 (get-in result [:target-registry :scene-msaa :sample-count])))
    (is (= :hdr (get-in result [:target-registry :scene-msaa :resolve-to])))
    (is (= 1 (get-in result [:target-registry :hdr :sample-count])))
    (is (= :scene-msaa (get-in result [:target-registry :hdr :resolved-from])))
    (is (= {:resource/kind :target-texture :target/id :hdr}
           (get-in result [:passes 2 :draws 0 :op :resource])))))


(deftest msaa-grammar-refusals
  (let [hdr {:op/kind :target/push :target/id :hdr :target/width 64 :target/height 48}]
    (doseq [overrides [{:target/sample-count 4}
                       {:target/sample-count 4, :target/resolve-to :missing}
                       {:target/sample-count 4, :target/resolve-to :default}
                       {:target/sample-count 4, :target/resolve-to "hdr"}
                       {:target/sample-count 4, :target/resolve-to :scene-msaa}
                       {:target/sample-count 2}
                       {:target/sample-count 4.5}
                       {:target/sample-count 4, :target/resolve-to :hdr, :target/format :depth}
                       ;; resolve-to on a single-sample target
                       {:target/resolve-to :hdr}]
            :let [msaa (merge {:op/kind :target/push :target/id :scene-msaa
                               :target/width 64 :target/height 48} overrides)]]
      (is (= :validation-failure (msaa-reason [hdr {:op/kind :target/pop} msaa
                                               {:op/kind :target/pop}]))
          (str "expected refusal for " overrides))))
  ;; resolve target must not be the currently active target
  (is (= :validation-failure
         (msaa-reason [{:op/kind :target/push :target/id :hdr :target/width 64 :target/height 48}
                       {:op/kind :target/push :target/id :scene-msaa :target/width 64 :target/height 48
                        :target/sample-count 4 :target/resolve-to :hdr}
                       {:op/kind :target/pop}
                       {:op/kind :target/pop}]))))


(deftest msaa-resolve-descriptor-mismatch-refusals
  (let [hdr (fn [overrides]
              (merge {:op/kind :target/push :target/id :hdr
                      :target/width 64 :target/height 48 :target/format :rgba8}
                     overrides))
        msaa {:op/kind :target/push :target/id :scene-msaa :target/width 64 :target/height 48
              :target/format :rgba8 :target/sample-count 4 :target/resolve-to :hdr}]
    (doseq [hdr-overrides [{:target/width 32}
                           {:target/height 64}
                           {:target/format :rgba16f}]]
      (is (= :validation-failure
             (msaa-reason [(hdr hdr-overrides) {:op/kind :target/pop} msaa
                           {:op/kind :target/pop}]))
          (str "expected mismatch refusal for " hdr-overrides)))
    ;; a multisampled resolve receiver refuses (persistent 4x lifecycle target)
    (is (= :validation-failure
           (msaa-reason [msaa {:op/kind :target/pop}]
                        (assoc msaa-opts
                               :persistent-targets
                               {:hdr {:width 64 :height 48 :format :rgba8
                                      :sample-count 4 :initialized? true}}))))
    ;; resolving a second 4x target into the same persistent resolve target preserves metadata
    (is (= [:hdr :hdr]
           (->> (lower/lower-frame
                  [msaa {:op/kind :target/pop}
                   (assoc msaa :target/id :scene-msaa-2) {:op/kind :target/pop}]
                  (assoc msaa-opts
                         :persistent-targets
                         {:hdr {:width 64 :height 48 :format :rgba8
                                :sample-count 1 :initialized? true}}))
                :passes
                (keep :resolve-to)
                vec)))))


(deftest sampling-unresolved-multisampled-target-refuses
  (let [camera {:op/kind :camera3d/set :camera3d/projection :perspective
                :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 10.0}
        frame (fn [tail]
                (into [{:op/kind :target/push :target/id :hdr :target/width 64 :target/height 48}
                       {:op/kind :target/pop}
                       {:op/kind :target/push :target/id :scene-msaa :target/width 64 :target/height 48
                        :target/sample-count 4 :target/resolve-to :hdr}
                       {:op/kind :target/pop}]
                      tail))]
    (is (= :validation-failure
           (msaa-reason (frame [{:op/kind :draw/image :image/source :scene-msaa :rect [0 0 8 8]}]))))
    ;; sampling while the multisampled target is active refuses too
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :hdr :target/width 64 :target/height 48}
                         {:op/kind :target/pop}
                         {:op/kind :target/push :target/id :scene-msaa :target/width 64 :target/height 48
                          :target/sample-count 4 :target/resolve-to :hdr}
                         {:op/kind :draw/image :image/source :scene-msaa :rect [0 0 8 8]}
                         {:op/kind :target/pop}])))
    ;; sampling the active resolve-to target while the multisampled pass is open refuses
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :hdr :target/width 64 :target/height 48}
                         {:op/kind :target/pop}
                         {:op/kind :target/push :target/id :scene-msaa :target/width 64 :target/height 48
                          :target/sample-count 4 :target/resolve-to :hdr}
                         {:op/kind :draw/image :image/source :hdr :rect [0 0 8 8]}
                         {:op/kind :target/pop}])))
    ;; 3D texture sources are covered by the same rule
    (is (= :validation-failure
           (msaa-reason (frame [camera
                                {:op/kind :draw3d/mesh :vertices [[0 0 0] [1 0 0] [0 1 0]]
                                 :indices [[0 1 2]] :fill [1 1 1 1] :uvs [[0 0] [1 0] [0 1]]
                                 :texture/source :scene-msaa}]))))))


(deftest msaa-persistent-resolve-target-sampling-and-revisions
  (let [entry {:width 64 :height 48 :format :rgba8 :revision 5 :initialized? true}
        opts (assoc msaa-opts :persistent-targets {:hdr entry})
        frame (fn [expected]
                [{:op/kind :target/push :target/id :scene-msaa :target/width 64 :target/height 48
                  :target/sample-count 4 :target/resolve-to :hdr}
                 {:op/kind :target/pop}
                 (cond-> {:op/kind :draw/image :image/source :hdr :rect [0 0 8 8]}
                   (some? expected) (assoc :target/expected-revision expected))])]
    (is (nil? (msaa-reason (frame nil) opts)))
    (is (nil? (msaa-reason (frame 5) opts)))
    (is (= :target-revision-mismatch (msaa-reason (frame 4) opts)))
    ;; the resolve write lands in the registry with the persistent descriptor
    (is (= {:id :hdr :width 64 :height 48 :format :rgba8 :sample-count 1
            :resolved-from :scene-msaa}
           (get-in (lower/lower-frame (subvec (frame nil) 0 2) opts)
                   [:target-registry :hdr])))
    ;; a persistent 4x target refuses :target/sample-count on the push (lifecycle-owned)
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :pmsaa :target/persistent? true
                          :target/load :clear :target/next-revision 1
                          :target/sample-count 4 :target/resolve-to :hdr}
                         {:op/kind :target/pop}] opts)))))


(deftest csm-shadow-source-lowering-and-refusals
  (let [mat16 [1.0 0.0 0.0 0.0 0.0 1.0 0.0 0.0 0.0 0.0 1.0 0.0 0.0 0.0 0.0 1.0]
        cam {:op/kind :camera3d/set :camera3d/projection :perspective
             :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 120.0}
        c-pushes (fn [ids]
                   (vec (mapcat (fn [id]
                                  [{:op/kind :target/push :target/id id
                                    :target/width 32 :target/height 32 :target/format :depth}
                                   {:op/kind :target/pop}])
                                ids)))
        mesh (fn [shadow]
               {:op/kind :draw3d/mesh
                :vertices [[0 0 0] [1 0 0] [0 1 0]]
                :indices [[0 1 2]]
                :fill [1 1 1 1]
                :shadow/source shadow})
        four-cascades {:cascades [{:target/id :c0 :world-to-shadow mat16 :split-depth 10.0 :bias 0.001}
                                  {:target/id :c1 :world-to-shadow mat16 :split-depth 25.0 :bias 0.002}
                                  {:target/id :c2 :world-to-shadow mat16 :split-depth 60.0 :bias 0.004}
                                  {:target/id :c3 :world-to-shadow mat16 :split-depth 120.0 :bias 0.008}]
                       :filter :pcf-2x2-r1}
        lowered (lower/lower-frame (into (c-pushes [:c0 :c1 :c2 :c3]) [cam (mesh four-cascades)]) msaa-opts)]
    (is (= 4 (count (get-in (last (:passes lowered)) [:draws 0 :op :shadow/source :cascades]))))
    ;; >4 cascades refuses
    (is (= :validation-failure
           (msaa-reason (into (c-pushes [:c0 :c1 :c2 :c3 :c4])
                              [cam (mesh {:cascades (mapv (fn [id d] {:target/id id :world-to-shadow mat16 :split-depth d :bias 0.001})
                                                          [:c0 :c1 :c2 :c3 :c4] [5.0 10.0 20.0 50.0 100.0])})]))))
    ;; non-monotonic split-depth refuses
    (is (= :validation-failure
           (msaa-reason (into (c-pushes [:c0 :c1])
                              [cam (mesh {:cascades [{:target/id :c0 :world-to-shadow mat16 :split-depth 20.0 :bias 0.001}
                                                     {:target/id :c1 :world-to-shadow mat16 :split-depth 20.0 :bias 0.001}]})]))))
    ;; negative bias refuses
    (is (= :validation-failure
           (msaa-reason (into (c-pushes [:c0])
                              [cam (mesh {:cascades [{:target/id :c0 :world-to-shadow mat16 :split-depth 10.0 :bias -0.001}]})]))))
    ;; non-depth target refuses
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :color0 :target/width 32 :target/height 32 :target/format :rgba8}
                         {:op/kind :target/pop}
                         cam
                         (mesh {:cascades [{:target/id :color0 :world-to-shadow mat16 :split-depth 10.0 :bias 0.001}]})])))
    ;; single-map v5 :shadow/source normalizes to 1 cascade
    (let [single (lower/lower-frame
                   (into (c-pushes [:c0])
                         [cam (mesh {:target/id :c0 :world-to-shadow mat16 :bias 0.001 :filter :pcf-2x2-r1})])
                   msaa-opts)]
      (is (= 1 (count (get-in (last (:passes single)) [:draws 0 :op :shadow/source :cascades])))))
    ;; decreasing split-depth, empty/non-vector cascades, bad matrix, bad filter (:false/:invalid), missing/active target
    (is (= :validation-failure
           (msaa-reason (into (c-pushes [:c0 :c1])
                              [cam (mesh {:cascades [{:target/id :c0 :world-to-shadow mat16 :split-depth 30.0 :bias 0.001}
                                                     {:target/id :c1 :world-to-shadow mat16 :split-depth 10.0 :bias 0.001}]})]))))
    (is (= :validation-failure (msaa-reason [cam (mesh {:cascades []})])))
    (is (= :validation-failure (msaa-reason [cam (mesh {:cascades :not-a-vec})])))
    (is (= :validation-failure
           (msaa-reason (into (c-pushes [:c0])
                              [cam (mesh {:cascades [{:target/id :c0 :world-to-shadow [1 2 3] :split-depth 10.0 :bias 0.001}]})]))))
    (doseq [bad-filter [:invalid false nil]]
      (is (= :validation-failure
             (msaa-reason (into (c-pushes [:c0])
                                [cam (mesh {:target/id :c0 :world-to-shadow mat16 :bias 0.001 :filter bad-filter})])))))
    (is (= :validation-failure
           (msaa-reason [cam (mesh {:target/id :missing :world-to-shadow mat16 :bias 0.001})])))
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :c0 :target/width 32 :target/height 32 :target/format :depth}
                         cam
                         (mesh {:target/id :c0 :world-to-shadow mat16 :bias 0.001})
                         {:op/kind :target/pop}])))))


(deftest draw-post-ssao-and-bilateral-blur-lowering
  (let [inv-proj [1.0 0.0 0.0 0.0 0.0 1.0 0.0 0.0 0.0 0.0 1.0 0.0 0.0 0.0 0.0 1.0]
        cam {:op/kind :camera3d/set :camera3d/projection :perspective
             :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 100.0}
        mesh {:op/kind :draw3d/mesh :vertices [[0 0 0] [1 0 0] [0 1 0]] :indices [[0 1 2]] :fill [1 1 1 1]}
        frame [{:op/kind :target/push :target/id :scene-depth :target/width 64 :target/height 48 :target/format :depth}
               {:op/kind :target/pop}
               {:op/kind :target/push :target/id :ao :target/width 64 :target/height 48 :target/format :rgba8}
               {:op/kind :draw/post :post/kernel :ssao-r1
                :post/inputs {:depth :scene-depth}
                :post/params {:inv-projection inv-proj :radius 0.5 :bias 0.02}}
               {:op/kind :target/pop}
               {:op/kind :state/depth-test :enabled true}
               {:op/kind :state/depth-write :enabled true}
               {:op/kind :draw/post :post/kernel :ssao-bilateral-blur-r1
                :post/inputs {:color :ao :depth :scene-depth}
                :post/params {:spatial-sigma 1.2 :depth-sigma 0.02}}
               cam
               mesh]
        lowered (lower/lower-frame frame msaa-opts)
        ao-draw (get-in lowered [:passes 1 :draws 0])
        blur-draw (get-in lowered [:passes 2 :draws 0])
        mesh-draw (get-in lowered [:passes 3 :draws 0])]
    (is (= :ssao-r1 (get-in ao-draw [:op :post/kernel])))
    (is (= false (:depth-test blur-draw)))
    (is (= false (:depth-write blur-draw)))
    ;; :draw/post must NOT mutate subsequent authored depth-test / depth-write state
    (is (= true (:depth-test mesh-draw)))
    (is (= true (:depth-write mesh-draw)))
    ;; refusals: unknown kernel, missing :depth, missing :inv-projection
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :scene-depth :target/width 64 :target/height 48 :target/format :depth}
                         {:op/kind :target/pop}
                         {:op/kind :draw/post :post/kernel :unknown-r1 :post/inputs {:depth :scene-depth}}])))
    (is (= :validation-failure
           (msaa-reason [{:op/kind :draw/post :post/kernel :ssao-r1 :post/inputs {} :post/params {:inv-projection inv-proj}}])))
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :scene-depth :target/width 64 :target/height 48 :target/format :depth}
                         {:op/kind :target/pop}
                         {:op/kind :draw/post :post/kernel :ssao-r1 :post/inputs {:depth :scene-depth} :post/params {}}])))
    ;; v5 post kernels succeed with valid inputs and reject :tonemap-aces-r1
    (let [v5-chain [{:op/kind :target/push :target/id :hdr :target/width 64 :target/height 48 :target/format :rgba16f}
                    {:op/kind :target/pop}
                    {:op/kind :target/push :target/id :bright :target/width 32 :target/height 24 :target/format :rgba16f}
                    {:op/kind :draw/post :post/kernel :bloom-extract-r1 :post/inputs {:color :hdr} :post/params {:threshold 1.0}}
                    {:op/kind :target/pop}
                    {:op/kind :target/push :target/id :bx :target/width 32 :target/height 24 :target/format :rgba16f}
                    {:op/kind :draw/post :post/kernel :blur5-x-r1 :post/inputs {:color :bright}}
                    {:op/kind :target/pop}
                    {:op/kind :target/push :target/id :by :target/width 32 :target/height 24 :target/format :rgba16f}
                    {:op/kind :draw/post :post/kernel :blur5-y-r1 :post/inputs {:color :bx}}
                    {:op/kind :target/pop}
                    {:op/kind :draw/post :post/kernel :tonemap-reinhard-r1 :post/inputs {:color :hdr} :post/params {:exposure 1.0}}
                    {:op/kind :draw/post :post/kernel :tonemap-reinhard-bloom-r1 :post/inputs {:color :hdr :bloom :by}
                     :post/params {:exposure 1.0 :bloom-strength 0.2}}]]
      (is (nil? (msaa-reason v5-chain msaa-opts))))
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :hdr :target/width 32 :target/height 32 :target/format :rgba8}
                         {:op/kind :target/pop}
                         {:op/kind :draw/post :post/kernel :tonemap-aces-r1 :post/inputs {:color :hdr}}])))
    ;; :image/placeholder, :depth output target, mismatched input format, :ssao slot, active/4x input, and no-targets
    (is (= :validation-failure
           (msaa-reason [{:op/kind :draw/post :post/kernel :blur5-x-r1 :post/inputs {:color :image/placeholder}}])))
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :hdr :target/width 32 :target/height 32 :target/format :rgba8}
                         {:op/kind :target/pop}
                         {:op/kind :target/push :target/id :d :target/width 32 :target/height 32 :target/format :depth}
                         {:op/kind :draw/post :post/kernel :blur5-x-r1 :post/inputs {:color :hdr}}
                         {:op/kind :target/pop}])))
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :hdr :target/width 32 :target/height 32 :target/format :rgba8}
                         {:op/kind :target/pop}
                         {:op/kind :draw/post :post/kernel :ssao-r1 :post/inputs {:depth :hdr} :post/params {:inv-projection inv-proj}}])))
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :d :target/width 32 :target/height 32 :target/format :depth}
                         {:op/kind :target/pop}
                         {:op/kind :draw/post :post/kernel :ssao-bilateral-blur-r1 :post/inputs {:ssao :d :depth :d}}])))
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :d :target/width 32 :target/height 32 :target/format :depth}
                         {:op/kind :target/pop}
                         {:op/kind :target/push :target/id :ao :target/width 32 :target/height 32 :target/format :rgba8}
                         {:op/kind :target/pop}
                         {:op/kind :draw/post :post/kernel :ssao-bilateral-blur-r1 :post/inputs {:ssao :ao :depth :d}
                          :post/params {:depth-sigma 0.0}}])))
    (is (= :validation-failure
           (msaa-reason [{:op/kind :target/push :target/id :hdr :target/width 32 :target/height 32 :target/format :rgba8}
                         {:op/kind :draw/post :post/kernel :blur5-x-r1 :post/inputs {:color :hdr}}
                         {:op/kind :target/pop}])))
    (is (= :unsupported-op
           (msaa-reason [{:op/kind :draw/post :post/kernel :blur5-x-r1 :post/inputs {:color :hdr}}]
                        (assoc msaa-opts :supports-render-targets? false :persistent-targets {:hdr {:width 32 :height 32 :format :rgba8 :initialized? true}}))))))


(deftest taa-resolve-lowering-and-history-causality
  (let [opts (assoc msaa-opts
                    :persistent-targets
                    {:taa/hist-a {:width 64 :height 48 :format :rgba8 :revision 1 :initialized? true}
                     :taa/hist-b {:width 64 :height 48 :format :rgba8 :revision 1 :initialized? true}})
        cam {:op/kind :camera3d/set :camera3d/projection :perspective
             :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 100.0
             :camera3d/jitter [0.005 -0.004]}
        base-targets [{:op/kind :target/push :target/id :color :target/width 64 :target/height 48 :target/format :rgba8}
                      {:op/kind :target/pop}
                      {:op/kind :target/push :target/id :vel :target/width 64 :target/height 48 :target/format :rgba8}
                      {:op/kind :target/pop}]
        ;; Frame 1: init (:taa/history :none, no :history input) writes :taa/hist-a rev 2
        init-frame (into base-targets
                         [cam
                          {:op/kind :target/push :target/id :taa/hist-a :target/persistent? true
                           :target/load :clear :target/next-revision 2}
                          {:op/kind :draw/post :post/kernel :taa-resolve-r1
                           :post/inputs {:color :color :velocity :vel}
                           :post/params {:taa/history :none}}
                          {:op/kind :target/pop}])
        lowered-init (lower/lower-frame init-frame opts)
        ;; Frame 2: accumulate reads :taa/hist-a at expected rev 2 and writes :taa/hist-b rev 3
        opts-after-init (assoc-in opts [:persistent-targets :taa/hist-a :revision] 2)
        accum-frame (into base-targets
                          [cam
                           {:op/kind :target/push :target/id :taa/hist-b :target/persistent? true
                            :target/load :clear :target/next-revision 3}
                           {:op/kind :draw/post :post/kernel :taa-resolve-r1
                            :post/inputs {:color :color :velocity :vel :history :taa/hist-a}
                            :post/params {:taa/history :taa/hist-a :blend-factor 0.1}
                            :target/expected-revision 2}
                           {:op/kind :target/pop}])
        lowered-accum (lower/lower-frame accum-frame opts-after-init)]
    (is (= 2 (get-in lowered-init [:persistent-targets :taa/hist-a :revision])))
    (is (= 3 (get-in lowered-accum [:persistent-targets :taa/hist-b :revision])))
    ;; Reading :history without :target/expected-revision rejects; stale revision rejects
    (is (= :validation-failure
           (msaa-reason (into base-targets
                              [{:op/kind :target/push :target/id :taa/hist-b :target/persistent? true
                                :target/load :clear :target/next-revision 3}
                               {:op/kind :draw/post :post/kernel :taa-resolve-r1
                                :post/inputs {:color :color :velocity :vel :history :taa/hist-a}
                                :post/params {:taa/history :taa/hist-a}}
                               {:op/kind :target/pop}])
                        opts-after-init)))
    (is (= :target-revision-mismatch
           (msaa-reason accum-frame opts)))
    ;; :taa/history :none with :history input rejects; invalid jitter rejects
    (is (= :validation-failure
           (msaa-reason (into base-targets
                              [{:op/kind :draw/post :post/kernel :taa-resolve-r1
                                :post/inputs {:color :color :velocity :vel :history :taa/hist-a}
                                :post/params {:taa/history :none}
                                :target/expected-revision 1}])
                        opts)))
    (doseq [bad-jitter [nil [1.0] [1.0 2.0 3.0] :bad [1.0 ##NaN]]]
      (is (= :validation-failure
             (msaa-reason [(assoc cam :camera3d/jitter bad-jitter)]))))
    ;; :blend-factor boundaries: 1.0 valid, 0.0 / -0.1 / 1.01 / ##NaN reject
    (is (nil? (msaa-reason (into base-targets
                                 [{:op/kind :target/push :target/id :taa/hist-b :target/persistent? true
                                   :target/load :clear :target/next-revision 3}
                                  {:op/kind :draw/post :post/kernel :taa-resolve-r1
                                   :post/inputs {:color :color :velocity :vel :history :taa/hist-a}
                                   :post/params {:taa/history :taa/hist-a :blend-factor 1.0}
                                   :target/expected-revision 2}
                                  {:op/kind :target/pop}])
                           opts-after-init)))
    (doseq [bad-alpha [0.0 -0.1 1.01 ##NaN]]
      (is (= :validation-failure
             (msaa-reason (into base-targets
                                [{:op/kind :draw/post :post/kernel :taa-resolve-r1
                                  :post/inputs {:color :color :velocity :vel}
                                  :post/params {:taa/history :none :blend-factor bad-alpha}}])
                          opts))))
    ;; missing :color/:velocity, :depth inputs, non-persistent/mismatched/non-keyword :taa/history
    (is (= :validation-failure
           (msaa-reason (into base-targets
                              [{:op/kind :draw/post :post/kernel :taa-resolve-r1
                                :post/inputs {:velocity :vel} :post/params {:taa/history :none}}]))))
    (is (= :validation-failure
           (msaa-reason (into base-targets
                              [{:op/kind :draw/post :post/kernel :taa-resolve-r1
                                :post/inputs {:color :color} :post/params {:taa/history :none}}]))))
    (let [depth-opts (assoc-in opts [:persistent-targets :taa/depth-hist]
                               {:width 64 :height 48 :format :depth :revision 1 :initialized? true})]
      (is (= :validation-failure
             (msaa-reason [{:op/kind :target/push :target/id :d :target/width 64 :target/height 48 :target/format :depth}
                           {:op/kind :target/pop}
                           {:op/kind :target/push :target/id :v :target/width 64 :target/height 48 :target/format :rgba8}
                           {:op/kind :target/pop}
                           {:op/kind :draw/post :post/kernel :taa-resolve-r1
                            :post/inputs {:color :d :velocity :v} :post/params {:taa/history :none}}])))
      (is (= :validation-failure
             (msaa-reason [{:op/kind :target/push :target/id :c :target/width 64 :target/height 48 :target/format :rgba8}
                           {:op/kind :target/pop}
                           {:op/kind :target/push :target/id :d :target/width 64 :target/height 48 :target/format :depth}
                           {:op/kind :target/pop}
                           {:op/kind :draw/post :post/kernel :taa-resolve-r1
                            :post/inputs {:color :c :velocity :d} :post/params {:taa/history :none}}])))
      (is (= :validation-failure
             (msaa-reason (into base-targets
                                [{:op/kind :draw/post :post/kernel :taa-resolve-r1
                                  :post/inputs {:color :color :velocity :vel :history :taa/depth-hist}
                                  :post/params {:taa/history :taa/depth-hist}
                                  :target/expected-revision 1}])
                          depth-opts))))
    (is (= :validation-failure
           (msaa-reason (into base-targets
                              [{:op/kind :target/push :target/id :local-h :target/width 64 :target/height 48 :target/format :rgba8}
                               {:op/kind :target/pop}
                               {:op/kind :draw/post :post/kernel :taa-resolve-r1
                                :post/inputs {:color :color :velocity :vel :history :local-h}
                                :post/params {:taa/history :local-h}
                                :target/expected-revision 1}]))))
    (is (= :validation-failure
           (msaa-reason (into base-targets
                              [{:op/kind :draw/post :post/kernel :taa-resolve-r1
                                :post/inputs {:color :color :velocity :vel :history :taa/hist-a}
                                :post/params {:taa/history :taa/hist-b}
                                :target/expected-revision 1}])
                        opts)))
    (is (= :validation-failure
           (msaa-reason (into base-targets
                              [{:op/kind :draw/post :post/kernel :taa-resolve-r1
                                :post/inputs {:color :color :velocity :vel}
                                :post/params {:taa/history "hist-a"}}])
                        opts)))))


(deftest xr-asymmetric-eye-projection
  (let [eye-ops (fn [eye offset]
                  [{:op/kind :xr/eye-begin :xr/eye eye}
                   {:op/kind :camera3d/set-v5
                    :camera3d/view-matrix (m/identity-mat4)
                    :camera3d/projection-matrix [1 0 0 0, 0 1 0 0, offset 0 -1 -1, 0 0 -1 0]}
                   {:op/kind :draw3d/lines :vertices [[0 0 -2] [0 1 -2]]
                    :color [1 1 1 1]}
                   {:op/kind :xr/eye-end}])
        ops (into (eye-ops :left 0.2) (eye-ops :right -0.3))
        opts {:surface/kind :xr-stereo :xr/environment-blend :alpha-blend
              :viewport-size [100 80]}
        passes (:passes (lower/lower-frame ops opts))
        mvps (map #(get-in % [:draws 0 :mvp]) passes)
        x-ndc (fn [mvp]
                (let [[x _ _ w] (m/clip-coords mvp [0 0 -2])]
                  (/ x w)))]
    (is (= [:left :right] (mapv :xr/eye passes)))
    (is (= [[0 0 0 0] [0 0 0 0]] (mapv #(get-in % [:color :clear-value]) passes)))
    (is (approx-vec= [-0.2 0.3] (map x-ndc mvps)))
    (is (approx-vec= [40 65] (map #(:screen-x (m/project % [0 0 -2] 100 80)) mvps)))
    (let [clear {:op/kind :frame/clear :color [0 0 0 1]}
          overridden (into [(first ops) clear] (rest ops))]
      (is (= [0 0 0 1] (get-in (lower/lower-frame overridden opts)
                               [:passes 0 :color :clear-value]))))))


(deftest rejects-invalid-xr-eye-scopes
  (let [left {:op/kind :xr/eye-begin :xr/eye :left}
        right {:op/kind :xr/eye-begin :xr/eye :right}
        end {:op/kind :xr/eye-end}
        xr {:surface/kind :xr-stereo}]
    (doseq [[ops opts] [[[left end] {}] [[end] {}]
                        [[left left end end] xr] [[end] xr] [[left] xr]
                        [[left end left end] xr]
                        [[right end right end] xr]
                        [[(assoc left :xr/eye :center) end] xr]
                        [[{:op/kind :target/push :target/id :off :target/width 16 :target/height 16}
                          left end {:op/kind :target/pop}]
                         (assoc xr :supports-render-targets? true)]
                        [[left {:op/kind :transform/push :translate [1 2]} end {:op/kind :transform/pop}] xr]]]
      (is (= :validation-failure
             (try (lower/lower-frame ops opts) nil
                  (catch #?(:cljd Object :cljs :default :clj Exception) e
                    (:dao.postgraphics/reason (ex-data e)))))))))


(deftest rejects-invalid-explicit-projection
  (doseq [projection [[1] (vec (repeat 16 0))]]
    (is (= :validation-failure
           (try (lower/validate-camera! {:op/kind :camera3d/set-v5
                                         :camera3d/view-matrix (m/identity-mat4)
                                         :camera3d/projection-matrix projection})
                nil
                (catch #?(:cljd Object :cljs :default :clj Exception) e
                  (:dao.postgraphics/reason (ex-data e)))))))
  ;; Large-scale orthographic projection matrix with |det| < 1e-6 must be admitted
  (is (nil? (lower/validate-camera! {:op/kind :camera3d/set-v5
                                     :camera3d/view-matrix (m/identity-mat4)
                                     :camera3d/projection-matrix [0.01 0 0 0, 0 0.01 0 0, 0 0 -0.005 0, 0 0 0 1]})))
  ;; Non-identity :camera3d/view-matrix derives :camera-pos and :xr/environment-blend :opaque defaults clear
  (let [vmat [1 0 0 0, 0 1 0 0, 0 0 1 0, 0 0 -5 1]
        lowered (lower/lower-frame [{:op/kind :xr/eye-begin :xr/eye :left}
                                    {:op/kind :camera3d/set-v5
                                     :camera3d/view-matrix vmat
                                     :camera3d/projection-matrix [1 0 0 0, 0 1 0 0, 0 0 -1 -1, 0 0 -1 0]}
                                    {:op/kind :draw3d/lines :vertices [[0 0 -2] [0 1 -2]] :color [1 1 1 1]}
                                    {:op/kind :xr/eye-end}]
                                   {:surface/kind :xr-stereo :xr/environment-blend :opaque})]
    (is (approx-vec= [0.0 0.0 5.0] (get-in lowered [:passes 0 :draws 0 :camera-pos])))
    (is (nil? (get-in lowered [:passes 0 :color :clear-value])))))


(def xr-quad
  {:op/kind :xr/layer-quad :layer/id :panel :layer/source [:external :foreign/id]
   :layer/space :world :layer/pose {:position [0 0 -2] :orientation [0 0 0 1]}
   :layer/size [2 4] :layer/order 10 :layer/alpha-mode :opaque :op/meta {:panel :workspace}})


(deftest xr-compositor-layer-geometry
  (let [head {:position [3 4 5] :orientation [0 1 0 0]}
        local (assoc xr-quad :layer/id :head :layer/space :head-locked)
        cylinder (assoc local :op/kind :xr/layer-cylinder :layer/id :curve :layer/radius-m 3)
        lowered (lower/lower-frame [xr-quad local cylinder]
                                   {:surface/kind :xr-stereo :xr/head-pose head})
        [world locked curve] (:geometry-report lowered)]
    (is (= [:panel :head :curve] (mapv :layer/id (:xr/layers lowered))))
    (is (= [0 1 2] (mapv :layer/submission-index (:geometry-report lowered))))
    (is (= {:xr/layer? true :layer/id :panel :layer/order 10 :layer/submission-index 0
            :layer/space :world :region/space :world-3d :op/meta {:panel :workspace}}
           (dissoc world :quad3d)))
    (is (= [[-1.0 -2.0 -2.0] [1.0 -2.0 -2.0] [1.0 2.0 -2.0] [-1.0 2.0 -2.0]]
           (:quad3d world)))
    (is (= [[4.0 2.0 7.0] [2.0 2.0 7.0] [2.0 6.0 7.0] [4.0 6.0 7.0]]
           (:quad3d locked)))
    (is (= {:pose {:position [3.0 4.0 7.0] :orientation [0.0 1.0 0.0 0.0]}
            :radius-m 3 :width-m 2 :height-m 4}
           (:xr/cylinder curve)))))


(deftest xr-compositor-layer-refusals
  (let [opts {:surface/kind :xr-stereo :supports-render-targets? true}
        bad-frames [[{:op/kind :xr/eye-begin :xr/eye :left} xr-quad {:op/kind :xr/eye-end}]
                    [{:op/kind :target/push :target/id :off :target/width 16 :target/height 16}
                     xr-quad {:op/kind :target/pop}]
                    [xr-quad xr-quad]
                    [(assoc-in xr-quad [:layer/pose :orientation] [0 0 0 2])]
                    [(assoc xr-quad :layer/size [2 0])]
                    [(assoc xr-quad :op/kind :xr/layer-cylinder :layer/radius-m -1)]
                    [(assoc xr-quad :layer/source :missing)]
                    [(assoc xr-quad :layer/source [:external])]
                    [(assoc xr-quad :layer/space :head-locked)]]
        refusal (fn [ops opts]
                  (try (lower/lower-frame ops opts) nil
                       (catch #?(:cljd Object :cljs :default :clj Exception) e
                         (ex-data e))))]
    (doseq [[ops options] (conj (mapv #(vector % opts) bad-frames) [[xr-quad] {}])]
      (is (= :validation-failure (:dao.postgraphics/reason (refusal ops options))) (pr-str ops)))
    (is (= {:dao.postgraphics/reason :wgpu/unsupported :event :wgpu/unsupported :code -8}
           (refusal [xr-quad] (assoc opts :xr/capabilities {:max-quad-layers 0}))))
    ;; Pose quaternion norm boundary (<= 1e-4 accepted, > 1e-4 rejected), odd-length seq pose, bad fields
    (is (some? (lower/lower-frame [(assoc-in xr-quad [:layer/pose :orientation] [0 0 0 1.00005])] opts)))
    (doseq [bad-layer [(assoc-in xr-quad [:layer/pose :orientation] [0 0 0 1.0002])
                       (assoc xr-quad :layer/pose '(:position [0 0 0]))
                       (assoc xr-quad :layer/id "panel")
                       (assoc xr-quad :layer/space :stage)
                       (assoc xr-quad :layer/alpha-mode :additive)
                       (assoc xr-quad :layer/order ##NaN)
                       (assoc xr-quad :op/kind :xr/layer-cylinder)]]
      (is (= :validation-failure (:dao.postgraphics/reason (refusal [bad-layer] opts)))))
    ;; Invalid :xr/head-pose for :head-locked
    (is (= :validation-failure
           (:dao.postgraphics/reason (refusal [(assoc xr-quad :layer/space :head-locked)]
                                              (assoc opts :xr/head-pose {:position [0 0 0] :orientation [0 0 0 2]})))))
    ;; Target sources: frame-local color target, :depth target refusal, active target refusal,
    ;; 4x MSAA refusal vs resolved 1x target, persistent target expected-revision match/mismatch
    (let [local-color [{:op/kind :target/push :target/id :ui :target/width 32 :target/height 32 :target/format :rgba8}
                       {:op/kind :target/pop}
                       (assoc xr-quad :layer/source :ui)]
          depth-target [{:op/kind :target/push :target/id :d :target/width 32 :target/height 32 :target/format :depth}
                        {:op/kind :target/pop}
                        (assoc xr-quad :layer/source :d)]
          active-target [{:op/kind :target/push :target/id :ui :target/width 32 :target/height 32 :target/format :rgba8}
                         (assoc xr-quad :layer/source :ui)
                         {:op/kind :target/pop}]
          msaa-pair [{:op/kind :target/push :target/id :hdr :target/width 32 :target/height 32 :target/format :rgba8}
                     {:op/kind :target/pop}
                     {:op/kind :target/push :target/id :msaa :target/width 32 :target/height 32
                      :target/format :rgba8 :target/sample-count 4 :target/resolve-to :hdr}
                     {:op/kind :target/pop}]
          p-opts (assoc opts :persistent-targets
                        {:panel {:width 32 :height 32 :format :rgba8 :revision 2 :initialized? true}
                         :uninit {:width 32 :height 32 :format :rgba8 :revision 1 :initialized? false}})]
      (is (some? (lower/lower-frame local-color opts)))
      (is (= :validation-failure (:dao.postgraphics/reason (refusal depth-target opts))))
      (is (= :validation-failure (:dao.postgraphics/reason (refusal active-target opts))))
      (is (= :validation-failure (:dao.postgraphics/reason (refusal (conj msaa-pair (assoc xr-quad :layer/source :msaa)) opts))))
      (is (some? (lower/lower-frame (conj msaa-pair (assoc xr-quad :layer/source :hdr)) opts)))
      (is (= :validation-failure (:dao.postgraphics/reason (refusal [(assoc xr-quad :layer/source :uninit)] p-opts))))
      (is (= :validation-failure
             (:dao.postgraphics/reason
               (refusal [{:op/kind :target/push :target/id :ui :target/width 32 :target/height 32 :target/format :rgba8}
                         {:op/kind :target/pop}
                         (assoc xr-quad :layer/source :ui :target/expected-revision 1)]
                        p-opts))))
      ;; Pre-write persistent layer read at rev 2 followed by rev 3 write in the same frame succeeds
      (is (some? (lower/lower-frame [(assoc xr-quad :layer/source :panel :target/expected-revision 2)
                                     {:op/kind :target/push :target/id :panel :target/persistent? true
                                      :target/load :clear :target/next-revision 3}
                                     {:op/kind :target/pop}]
                                    p-opts)))
      ;; Mismatched :target/expected-revision throws :target-revision-mismatch
      (is (= :target-revision-mismatch
             (:dao.postgraphics/reason
               (refusal [(assoc xr-quad :layer/source :panel :target/expected-revision 1)] p-opts)))))))


(deftest shared-axis-aligned-2d-refuses-3d-transforms
  (let [pv-meta {:node-id ::pv :foreign/id ::pv :foreign/surface {:mode :platform-view}}
        pv-op {:op/kind :meta/region :rect [10 10 40 20] :op/meta pv-meta}
        reason (fn [frame]
                 (try
                   (lower/validate-frame! frame {:viewport-width 100
                                                 :viewport-height 100
                                                 :postgraphics/version 6})
                   nil
                   (catch #?(:cljd Object :clj Exception :cljs js/Error) e
                     (:dao.postgraphics/reason (ex-data e)))))]
    (is (m/axis-aligned-2d? (m/identity-mat4)))
    (is (m/axis-aligned-2d? (m/mat4-mul (m/mat4-translation [5 10]) (m/mat4-scale [2 3]))))
    (doseq [op [{:op/kind :transform/push :translate [0 0 -2]}
                {:op/kind :transform/push :rotate [0.5 0 0]}
                {:op/kind :transform/push :rotate [0 0.5 0]}
                {:op/kind :transform/push :rotate 0.25}
                {:op/kind :transform/push :scale [1 1 2]}]]
      (is (not (m/axis-aligned-2d? (m/op->mat4 op)))
          (str "expected false for " (pr-str op)))
      (is (= :foreign-surface/unsupported
             (reason [op pv-op {:op/kind :transform/pop}]))))
    (is (nil? (reason [{:op/kind :transform/push :translate [5 10]}
                       {:op/kind :transform/push :scale [2 1]}
                       pv-op
                       {:op/kind :transform/pop}
                       {:op/kind :transform/pop}])))
    ;; Shared with dao.gui.foreign-surface
    (is (= :non-axis-aligned-transform
           (get-in (foreign/step nil
                                 [{:op/kind :transform/push :translate [0 0 -2]}
                                  pv-op
                                  {:op/kind :transform/pop}])
                   [:effects 0 :reason])))))


(deftest phase3-path-styling-validation
  (let [opts {:viewport-width 100 :viewport-height 100 :supports-image? true :supports-render-targets? true}
        reason (fn [ops]
                 (try (lower/lower-frame ops opts) nil
                      (catch #?(:cljd Object :cljs :default :clj Exception) e
                        (:dao.postgraphics/reason (ex-data e)))))
        valid-path {:op/kind :draw/path
                    :segments [[:move-to 0 0] [:line-to 20 0] [:line-to 20 20] [:close]]
                    :fill [1 0 0 1]
                    :fill-rule :evenodd
                    :stroke [0 1 0 1]
                    :stroke-width 2.0
                    :stroke-join :miter
                    :stroke-cap :round
                    :miter-limit 2.5
                    :stroke-dash [4 0 2]
                    :stroke-dash-offset -1.5}]
    (is (some? (lower/lower-frame [valid-path] opts)))
    (doseq [bad [(assoc valid-path :stroke-join :sharp)
                 (assoc valid-path :stroke-cap :diamond)
                 (assoc valid-path :fill-rule :winding)
                 (assoc valid-path :miter-limit 0.5)
                 (assoc valid-path :miter-limit ##NaN)
                 (assoc valid-path :stroke-dash [])
                 (assoc valid-path :stroke-dash [0 0])
                 (assoc valid-path :stroke-dash [4 -1])
                 (assoc valid-path :stroke-dash [1.0e-13 1.0e-13])
                 (assoc valid-path :stroke-dash [1.0e-15 1.0])
                 (assoc valid-path :stroke-dash [0.02 0.02])
                 (assoc valid-path :stroke-dash [0.01])
                 (assoc valid-path :stroke-dash-offset ##Inf)]]
      (is (= :validation-failure (reason [bad])) (pr-str bad)))))


(deftest dash-period-overflow-is-rejected-at-frame-validation
  (doseq [dash [[1.0e308 1.0e308] [1.0e308]]]
    (let [error (try
                  (lower/validate-frame! [{:op/kind :draw/stroke-rect :rect [0 0 10 10]
                                           :color [1 0 0 1] :stroke-dash dash}])
                  nil
                  (catch #?(:cljd Object :cljs js/Error :default Exception) e e))]
      (is (= :validation-failure (:dao.postgraphics/reason (ex-data error))))
      (is (re-find #":stroke-dash total period must be finite" (or (ex-message error) ""))))))


(deftest phase3-mesh-2d-and-instances-lowering
  (let [opts {:viewport-width 100 :viewport-height 100 :supports-image? true :supports-render-targets? true}
        reason (fn [ops]
                 (try (lower/lower-frame ops opts) nil
                      (catch #?(:cljd Object :cljs :default :clj Exception) e
                        (:dao.postgraphics/reason (ex-data e)))))
        mesh {:op/kind :draw/mesh-2d
              :vertices [[0 0] [10 0] [0 10]]
              :indices [[0 1 2]]
              :colors [[1 0 0 1] [0 1 0 1] [0 0 1 1]]
              :uvs [[0 0] [1 0] [0 1]]
              :resource/id :tri-2d
              :instances [{:pos-scale [5 6 2 3] :uv-rect [0 0 0.5 0.5] :rotation 0.25 :color [0.5 0.5 0.5 1.0]}]}]
    (let [lowered (lower/lower-frame [mesh] opts)
          d (get-in lowered [:passes 0 :draws 0])]
      (is (= :draw/mesh-2d (:op/kind d)))
      (is (= [{:pos-scale [5.0 6.0 2.0 3.0] :uv-rect [0.0 0.0 0.5 0.5] :rotation 0.25 :color [0.5 0.5 0.5 1.0]}]
             (get-in d [:op :instances]))))
    (is (some? (lower/lower-frame [{:op/kind :draw/mesh-2d :vertices [] :indices []}] opts)))
    (doseq [bad [(assoc mesh :vertices [[0 0 0]])
                 (assoc mesh :indices [[0 1 3]])
                 (assoc mesh :colors [[1 0 0 1]])
                 (assoc mesh :uvs [[0 0]])
                 (assoc mesh :resource/id nil)
                 (assoc mesh :instances :not-a-vec)
                 (assoc mesh :instances [{:color [-0.1 0 0 1]}])
                 (assoc mesh :instances [{:color [1.1 0 0 1]}])
                 (assoc mesh :instances [{:rotation ##NaN}])
                 {:op/kind :draw/image :rect [0 0 8 8] :image/source :image/placeholder
                  :instances [{:color [0 0 2 1]}]}]]
      (is (= :validation-failure (reason [bad])) (pr-str bad)))))


(deftest phase3-stencil-clips-validation-and-lowering
  (let [opts {:viewport-width 100 :viewport-height 100 :supports-image? true :supports-render-targets? true}
        reason (fn [ops]
                 (try (lower/lower-frame ops opts) nil
                      (catch #?(:cljd Object :cljs :default :clj Exception) e
                        (:dao.postgraphics/reason (ex-data e)))))
        ops [{:op/kind :clip/push-rect :rect [5 5 80 80]}
             {:op/kind :transform/push :rotate 0.4}
             {:op/kind :clip/push-oriented-rect :rect [10 10 40 20]}
             {:op/kind :transform/push :translate [3 4]}
             {:op/kind :clip/push-path :segments [[:move-to 0 0] [:line-to 20 0] [:line-to 20 20] [:close]]
              :fill-rule :evenodd}
             {:op/kind :transform/push :scale [2 2]}
             {:op/kind :draw/fill-rect :rect [0 0 10 10] :color [1 0 0 1]}
             {:op/kind :transform/pop}
             {:op/kind :clip/pop}
             {:op/kind :transform/pop}
             {:op/kind :clip/pop}
             {:op/kind :transform/pop}
             {:op/kind :clip/pop}]
        lowered (lower/lower-frame ops opts)
        draw (get-in lowered [:passes 0 :draws 0])
        [c1 c2] (:stencil-clips draw)]
    (is (= 2 (count (:stencil-clips draw))))
    (is (= :oriented-rect (:clip/kind c1)))
    (is (= :path (:clip/kind c2)))
    (is (= :evenodd (get-in c2 [:op :fill-rule])))
    (is (not= (:model-m c1) (:model-m c2)))
    ;; Parent :clip/push-rect [5 5 80 80] in y-up cart (h=100) maps to screen y=15.
    (is (= [5.0 15.0 80.0 80.0] (:scissor c1)))
    ;; Depth 255 accepted; 256 rejected.
    (let [pushes-255 (vec (concat (repeat 255 {:op/kind :clip/push-oriented-rect :rect [0 0 10 10]})
                                  (repeat 255 {:op/kind :clip/pop})))
          pushes-256 (vec (concat (repeat 256 {:op/kind :clip/push-oriented-rect :rect [0 0 10 10]})
                                  (repeat 256 {:op/kind :clip/pop})))]
      (is (some? (lower/lower-frame pushes-255 opts)))
      (is (= :validation-failure (reason pushes-256))))
    ;; Unbalanced clip inside frame or XR eye scope, or platform-view inside stencil clip rejected.
    (is (= :validation-failure (reason [{:op/kind :clip/push-oriented-rect :rect [0 0 10 10]}])))
    (is (= :validation-failure (reason [{:op/kind :clip/push-oriented-rect :rect [0 0 0 10]} {:op/kind :clip/pop}])))
    (is (= :validation-failure (reason [{:op/kind :clip/push-path :segments [[:line-to 1 1]]} {:op/kind :clip/pop}])))
    (is (= :validation-failure (reason [{:op/kind :clip/push-path :segments [[:move-to 0 0] [:line-to 10 0]]
                                         :fill-rule :bad}
                                        {:op/kind :clip/pop}])))
    (is (= :validation-failure
           (try (lower/lower-frame [{:op/kind :xr/eye-begin :xr/eye :left}
                                    {:op/kind :clip/push-oriented-rect :rect [0 0 10 10]}
                                    {:op/kind :xr/eye-end}
                                    {:op/kind :clip/pop}]
                                   (assoc opts :surface/kind :xr-stereo))
                nil
                (catch #?(:cljd Object :cljs :default :clj Exception) e
                  (:dao.postgraphics/reason (ex-data e))))))
    (is (= :foreign-surface/unsupported
           (reason [{:op/kind :clip/push-oriented-rect :rect [0 0 10 10]}
                    {:op/kind :meta/region :rect [0 0 5 5]
                     :op/meta {:node-id :pv :foreign/id :pv :foreign/surface {:mode :platform-view}}}
                    {:op/kind :clip/pop}])))))


(deftest atlas-validation-is-scoped-to-the-snapshot-object
  (let [atlas (font/default-atlas)
        draw {:op/kind :draw/text :text "A" :position [20 20] :align :end
              :font-size 20 :font/atlas atlas}
        advance-path [:font/atlas :atlas/glyphs 0x41 :advance]
        invalid-draw (assoc-in draw advance-path "bad")
        valid-draw (assoc-in draw advance-path 10.0)
        error (try
                (lower/lower-frame [draw invalid-draw])
                nil
                (catch #?(:cljd Object :cljs js/Error :default Exception) e e))]
    (is (= :validation-failure (:dao.postgraphics/reason (ex-data error))))
    (is (re-find #":advance" (or (ex-message error) "")))
    (is (approx-vec= [8.0 10.0]
                     (mapv :baseline-x (mapcat :draws (:passes (lower/lower-frame [draw valid-draw]))))))))


(deftest repeated-text-draws-reuse-atlas-validation
  (let [atlas (font/default-atlas)
        draw {:op/kind :draw/text :text "A" :position [20 20] :font/atlas atlas}
        frame (vec (repeat 20 draw))
        lower-draws #(mapv (juxt :pipeline :text :baseline-x :baseline-y)
                           (mapcat :draws (:passes (lower/lower-frame frame))))
        expected (vec (repeat 20 [:text "A" 20.0 20.0]))]
    (is (= expected
           #?(:cljd (lower-draws)
              :default
              (let [calls (atom [])
                    check-atlas! v/check-font-atlas!
                    result (with-redefs [v/check-font-atlas! (fn [snapshot]
                                                               (swap! calls conj snapshot)
                                                               (check-atlas! snapshot))]
                             (lower-draws))]
                (is (= 1 (count @calls)))
                (is (identical? atlas (first @calls)))
                result))))))


(deftest phase4-text-atlas-halo-path-and-transform-validation
  (let [reason (fn [frame]
                 (try (lower/lower-frame frame {:viewport-width 128 :viewport-height 128})
                      nil
                      (catch #?(:cljd Object :cljs :default :clj Exception) e
                        (:dao.postgraphics/reason (ex-data e)))))
        rgba-bytes (bytes/from-vector (vec (repeat (* 4 8 8) 255)))
        alpha-atlas {:atlas/id :custom/alpha :atlas/generation 1 :atlas/kind :alpha
                     :atlas/em-size 20.0 :atlas/pad-px 2.0
                     :atlas/texture {:width 8 :height 8 :rgba rgba-bytes}
                     :atlas/fallback 0x41
                     :atlas/glyphs {0x41 {:advance 10.0 :bearing-x 0.0 :bearing-y 16.0 :qw 8.0 :qh 18.0
                                          :u0 0.25 :v0 0.25 :u1 0.75 :v1 0.75}}}
        msdf-atlas {:atlas/id :custom/msdf :atlas/generation 2 :atlas/kind :msdf
                    :atlas/em-size 16.0 :atlas/px-range 4.0 :atlas/pad-px 2.0
                    :atlas/width 8 :atlas/height 8
                    :atlas/texture [:atlas :msdf-tex 1]
                    :atlas/fallback 0x41
                    :atlas/glyphs {0x41 {:advance 8.0 :bearing-x 0.0 :bearing-y 12.0 :qw 8.0 :qh 14.0
                                         :u0 0.25 :v0 0.25 :u1 0.75 :v1 0.75}}}]
    ;; Embedded and custom :alpha atlases reject :halo-width > 0 while accepting 0.0.
    (is (= :validation-failure (reason [{:op/kind :draw/text :text "A" :position [10 10] :halo-width 1.0}])))
    (is (= :validation-failure (reason [{:op/kind :draw/text :text "A" :position [10 10]
                                         :font/atlas alpha-atlas :halo-width 0.5}])))
    (is (some? (lower/lower-frame [{:op/kind :draw/text :text "A" :position [10 10] :halo-width 0.0}]
                                  {:viewport-width 128 :viewport-height 128})))
    ;; Malformed atlases and text fields are rejected.
    (is (= :validation-failure (reason [{:op/kind :draw/text :text "A" :position [10 10]
                                         :font/atlas (dissoc msdf-atlas :atlas/px-range)}])))
    (is (= :validation-failure (reason [{:op/kind :draw/text :text "A" :position [10 10] :halo-width -1.0
                                         :font/atlas msdf-atlas}])))
    (is (= :validation-failure (reason [{:op/kind :draw/text :text "A" :position [10 10] :path [[0 0]]}])))
    (is (= :validation-failure (reason [{:op/kind :draw/text :text "A" :position [10 10] :path-align :middle}])))
    (is (= :validation-failure (reason [{:op/kind :draw/text :text "A" :position [10 10] :glyphs-transform? 1}])))
    ;; :glyphs-transform? true retains local anchor, path, and :model-m while :atlas GPU ref lowers to :texture.
    (let [l-gpu (lower/lower-frame [{:op/kind :transform/push :translate [20 30] :scale [2 3]}
                                    {:op/kind :draw/text :text "AA" :position [4 5] :font-size 16.0
                                     :font/atlas msdf-atlas :halo-width 1.5 :halo-color [1 0 0 1]
                                     :rotation 0.25 :glyphs-transform? true
                                     :path [[0 0] [40 0]] :path-align :center :path-offset 2.0}
                                    {:op/kind :transform/pop}]
                                   {:viewport-width 128 :viewport-height 128})
          draw-gpu (first (get-in l-gpu [:passes 0 :draws]))]
      (is (true? (:glyphs-transformed? draw-gpu)))
      (is (some? (:model-m draw-gpu)))
      (is (= [[0.0 0.0] [40.0 0.0]] (:path draw-gpu)))
      (is (= {:resource/kind :atlas :atlas/id :msdf-tex :atlas/generation 1} (:texture draw-gpu)))
      (is (= 4.0 (:anchor-x draw-gpu)))
      (is (= 5.0 (:anchor-y draw-gpu))))
    ;; Screen-anchor mode transforms position & path points cleanly.
    (let [l-scr (lower/lower-frame [{:op/kind :transform/push :translate [20 30]}
                                    {:op/kind :draw/text :text "A" :position [4 5] :path [[1 2] [11 2]]}
                                    {:op/kind :transform/pop}]
                                   {:viewport-width 128 :viewport-height 128})
          draw-scr (first (get-in l-scr [:passes 0 :draws]))]
      (is (false? (:glyphs-transformed? draw-scr)))
      (is (nil? (:model-m draw-scr)))
      (is (approx-vec= [24.0 35.0] [(:baseline-x draw-scr) (:baseline-y draw-scr)]))
      (is (approx-vec= [21.0 32.0] (first (:path draw-scr)))))))


(deftest phase5-msaa-mesh-resolves-before-ordered-overlay
  (let [camera {:op/kind :camera3d/set :camera3d/projection :perspective
                :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 10}
        mesh {:op/kind :draw3d/mesh
              :vertices [[0 0 -2] [1 0 -2] [0 1 -2]] :indices [[0 1 2]] :fill [1 1 1 1]}
        base (msaa-frame)
        ops (into (conj (subvec base 0 3) camera mesh (nth base 4) (nth base 5))
                  [{:op/kind :draw/text :text "A" :position [0 16] :color [1 1 1 1]}])
        passes (:passes (lower/lower-frame ops msaa-opts))]
    (is (= [[:hdr 1 nil] [:scene-msaa 4 :hdr] [:scene-msaa 4 :hdr] [:default 1 nil]]
           (mapv (juxt :target :sample-count :resolve-to) passes)))
    (is (= [[] [] [:draw3d/mesh] [:draw/image :draw/text]]
           (mapv #(mapv :op/kind (:draws %)) passes)))))
