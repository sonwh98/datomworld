(ns dao.postgraphics.lowering-test
  "JVM-only lowering tests (CLJS lowering tests live in web/gpu_test.cljs)."
  (:require
    [clojure.test :refer [deftest is]]
    [dao.postgraphics.lowering :as lower]
    [dao.postgraphics.math :as m]))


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
        draws (get-in result [:passes 0 :draws])]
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
