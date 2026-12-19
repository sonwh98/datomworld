(ns dao.stream.ringbuffer
  "Fixed-capacity, evict-oldest DaoStream v2 reference transport."
  (:require [dao.stream :as stream]))


(def transport-type :dao.stream/ringbuffer)
(def capacity-key :dao.stream.ringbuffer/capacity)


(defn- result
  [outcome]
  {:dao.stream/outcome outcome})


(defn- valid-spec?
  [spec {:keys [max-retained-bytes measure cursor-keys]}]
  (and (map? spec)
       (if cursor-keys
         (and (keyword? (:dao.stream/type spec))
              (vector? cursor-keys) (= 2 (count cursor-keys))
              (every? keyword? cursor-keys) (apply not= cursor-keys))
         (= transport-type (:dao.stream/type spec)))
       (integer? (get spec capacity-key))
       (pos? (get spec capacity-key))
       (or (and (nil? measure) (nil? max-retained-bytes))
           (and (fn? measure) (integer? max-retained-bytes)
                (<= 0 max-retained-bytes 9007199254740991)))))


(defn- fresh-state
  [spec {:keys [measure max-retained-bytes cursor-keys]}]
  ;; The logical identity is carried in descriptors and cursors. It belongs to
  ;; DaoStream's portable data domain, unlike a host UUID object.
  (atom {:identity (str (random-uuid))
         :transport-type (:dao.stream/type spec)
         :capacity (get spec capacity-key)
         :measure measure :max-retained-bytes max-retained-bytes :cursor-keys cursor-keys
         :first 0 :tail 0 :values {} :sizes (when measure {}) :retained-bytes 0
         :closed? false :attachments {}}))


(defn- position-cursor
  [s position]
  (let [[id-key position-key] (or (:cursor-keys s)
                                  [:dao.stream.ringbuffer/identity :dao.stream.ringbuffer/position])]
    {id-key (:identity s) position-key position}))


(defn- retain
  [{:keys [capacity max-retained-bytes tail values sizes retained-bytes]
    :or {retained-bytes 0} :as s} value size]
  (let [next-tail (inc tail)
        remaining (when max-retained-bytes (- max-retained-bytes size))]
    (loop [oldest (:first s) entries values weights sizes total retained-bytes]
      (if (or (> (- next-tail oldest) capacity)
              (and remaining (> total remaining)))
        (recur (inc oldest) (dissoc entries oldest) (dissoc weights oldest)
               (- total (get weights oldest 0)))
        (assoc s :first oldest :tail next-tail :values (assoc entries tail value)
               :sizes (when weights (assoc weights tail size)) :retained-bytes (+ total size))))))


(declare attach!)


(deftype RingHandle
  [state attachment-id owner?]

  stream/IDaoStreamDescriptor

  (descriptor
    [_]
    (let [s @state]
      {:dao.stream/outcome :dao.stream/ok
       :dao.stream/descriptor {:dao.stream/type (get s :transport-type transport-type)
                               :dao.stream/identity (:identity s)}
       :dao.stream/identity (:identity s)}))


  stream/IDaoStreamReader

  (cursor
    [_ anchor]
    (let [s @state]
      (if (and (not owner?) (not (get-in s [:attachments attachment-id :open?])))
        (result :dao.stream/closed)
        (case anchor
          :dao.stream/oldest (assoc (result :dao.stream/ok)
                                    :dao.stream/cursor
                                    (position-cursor s (:first s)))
          :dao.stream/newest (assoc (result :dao.stream/ok)
                                    :dao.stream/cursor
                                    (position-cursor s (:tail s)))
          (result :dao.stream/invalid-anchor)))))


  (next
    [_ cursor-value]
    (let [s @state
          cursor-keys (:cursor-keys s)
          [id-key pos-key] (or cursor-keys
                               [:dao.stream.ringbuffer/identity :dao.stream.ringbuffer/position])
          id (get cursor-value id-key)
          pos (get cursor-value pos-key)]
      (cond
        (not (map? cursor-value)) (result :dao.stream/invalid-cursor)
        (if cursor-keys
          (not (and (string? id) (integer? pos) (<= 0 pos 9007199254740991)))
          (not (contains? cursor-value id-key))) (result :dao.stream/invalid-cursor)
        (not= (:identity s) id) (result :dao.stream/cursor-mismatch)
        (not (integer? pos)) (result :dao.stream/invalid-cursor)
        :else
        (let [frozen (when-not owner? (get-in s [:attachments attachment-id :tail]))
              visible-tail (if (some? frozen) frozen (:tail s))]
          (cond
            (< pos (:first s))
            ;; Recover at the earliest retained position, even if the
            ;; attachment's frozen tail was itself evicted.
            (assoc (result :dao.stream/gap) :dao.stream/cursor (position-cursor s (:first s)))
            (< pos visible-tail)
            {:dao.stream/outcome :dao.stream/ok
             :dao.stream/value (get (:values s) pos)
             :dao.stream/cursor (position-cursor s (inc pos))}
            (or (:closed? s) (some? frozen)) (result :dao.stream/end)
            :else (result :dao.stream/blocked))))))


  stream/IDaoStreamWriter

  (append!
    [_ value]
    ;; Check attachment liveness *inside* the one state transition.  A deref
    ;; before swap! permits an append that began before an attachment close to
    ;; land after it; this form gives append!/close! a single linearization point.
    (let [{:keys [measure max-retained-bytes]} @state
          size (if measure (measure value) 0)
          valid? (or (nil? measure) (and (integer? size) (<= 0 size max-retained-bytes)))
          out (volatile! nil)]
      (swap! state
             (fn [s]
               (cond
                 (or (:closed? s)
                     (and (not owner?) (not (get-in s [:attachments attachment-id :open?]))))
                 (do (vreset! out (result :dao.stream/closed)) s)
                 (not valid?)
                 (do (vreset! out (result :dao.stream/invalid-value)) s)
                 :else
                 (do (vreset! out (result :dao.stream/ok)) (retain s value size)))))
      @out))


  stream/IDaoStreamClosable

  (close!
    [_]
    (swap! state
           (fn [s]
             (if owner?
               (assoc s :closed? true)
               ;; Preserve the first frozen tail.  Later idempotent closes must
               ;; not make post-close values visible through this attachment.
               (if (get-in s [:attachments attachment-id :open?])
                 (assoc-in s [:attachments attachment-id]
                           {:open? false :tail (:tail s)})
                 s))))
    (result :dao.stream/ok)))


(defn create!
  "Create a ring buffer from a creation specification.
   Host options may supply :max-retained-bytes and a pure :measure returning
   the byte size of a value or nil for an inadmissible value. Eviction honors
   both ceilings in the same append. A private local transport may specify
   its descriptor type in spec with :cursor-keys [identity position]. Its
   cursors use a string identity and a nonnegative safe integer position."
  ([spec] (create! spec {}))
  ([spec options]
   (if-not (valid-spec? spec options)
     (result :dao.stream/invalid-spec)
     (let [state (fresh-state spec options)]
       {:dao.stream/outcome :dao.stream/ok
        :dao.stream/handle (RingHandle. state nil true)
        :dao.stream/identity (:identity @state)}))))


(defn- resolve-state
  [resolver identity]
  (let [x (if (fn? resolver) (resolver identity) (get resolver identity))]
    (cond (instance? RingHandle x) (.-state ^RingHandle x)
          #?(:cljd false
             :clj (instance? clojure.lang.IAtom x)
             :cljs (instance? cljs.core/Atom x)) x
          :else nil)))


(defn attach!
  "Attach using a host-owned resolver (identity -> handle/state)."
  [resolver descriptor]
  (if-not (and (map? descriptor)
               (= transport-type (:dao.stream/type descriptor))
               (contains? descriptor :dao.stream/identity))
    (result :dao.stream/invalid-descriptor)
    (if-let [state (resolve-state resolver (:dao.stream/identity descriptor))]
      ;; A resolver is host composition, not a trusted decoder.  Confirm that
      ;; its result actually denotes the descriptor's identity before minting a
      ;; handle; otherwise a mis-keyed directory silently attaches elsewhere.
      (if (and (= transport-type (get @state :transport-type transport-type))
               (= (:dao.stream/identity descriptor) (:identity @state)))
        (let [id (str (random-uuid))]
          (swap! state assoc-in [:attachments id] {:open? true})
          {:dao.stream/outcome :dao.stream/ok
           :dao.stream/handle (RingHandle. state id false)
           :dao.stream/attachment id})
        (result :dao.stream/not-found))
      (result :dao.stream/not-found))))


(defn make-attacher
  "Return a unary attach! closure over host-owned resolver state.
   This small directory is composition/test infrastructure, never a registry
   owned by DaoStream or this namespace."
  [resolver]
  (fn [descriptor] (attach! resolver descriptor)))
