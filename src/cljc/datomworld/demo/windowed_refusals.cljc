(ns datomworld.demo.windowed-refusals
  "Pure predicates classifying benign present-refusals for the windowed
   Earth/Moon shells. Portable (JVM/CLJS/CLJD/Jolt) so the skip semantics stay
   unit-testable outside the Jolt host. Every other refusal class and any
   :lost event stays fatal at the caller.")


(defn- refusal?
  [fact]
  (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event fact)))


(defn- any-lost?
  [facts]
  (some #(= :dao.nao.wgpu/lost (:dao.nao.wgpu/event %)) facts))


(defn occlusion-refusal?
  "A fully covered window makes the native surface refuse the present with a
   benign :validation fact (:detail \"surface occluded\"). Any other refusal
   class in the same batch keeps the frame fatal."
  [facts]
  (and (some #(and (refusal? %)
                   (= :validation (:dao.nao.wgpu/reason %))
                   (= "surface occluded" (:dao.nao.wgpu/detail %)))
             facts)
       (not-any? #(and (refusal? %)
                       (not (and (= :validation (:dao.nao.wgpu/reason %))
                                 (= "surface occluded" (:dao.nao.wgpu/detail %)))))
                 facts)
       (not (any-lost? facts))))


(defn stale-refusal?
  "Surface acquisition returns OUTDATED whenever macOS resizes, moves or
   minimizes the window (routine at startup). The transient :stale refusal is
   retryable on the next tick; the caller bounds consecutive skips so a
   generation-mismatch bug stays loud."
  [facts]
  (and (some #(and (refusal? %)
                   (= :stale (:dao.nao.wgpu/reason %)))
             facts)
       (not-any? #(and (refusal? %)
                       (not= :stale (:dao.nao.wgpu/reason %)))
                 facts)
       (not (any-lost? facts))))
