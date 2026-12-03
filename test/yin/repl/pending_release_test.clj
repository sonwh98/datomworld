(ns yin.repl.pending-release-test
  "The REPL host's pending-store-release retry (yin.repl.main): a store
   close that throws is recorded with the exact close operation that threw,
   the next `(use-store ...)` retries every recorded release once and
   states what is still pending in its outcome, a release past three
   consecutive failed retries is surfaced as the host's warning instead of
   silently accumulating, and a failed open that carries
   `:pending-release` keeps its retry handle through the swap path's error
   display. JVM-only: the registry is a process global and the durable
   locks are real JVM file locks."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.space.store.fs :as fs]
            [yin.repl.main :as repl.main]
            [yin.repl.store :as store])
  (:import (java.io File)
           (java.util.concurrent CountDownLatch)))


;; =============================================================================
;; Registry access and cleanup — the registry is one process global, so the
;; suite drains and resets it around each test and always releases the real
;; locks the entries still hold.
;; =============================================================================

(defn- registry-atom
  []
  #'yin.repl.main/pending-store-releases)


(defn- entry-keys
  []
  (set (keys (deref @(registry-atom)))))


(defn- reset-registry!
  []
  (doseq [{:keys [close!]} (vals (deref @(registry-atom)))
          :when close!]
    (try (close!) (catch Throwable _ nil)))
  (reset! @(registry-atom) {})
  (reset! @#'yin.repl.main/pending-release-overflow 0)
  (reset! @#'yin.repl.main/pending-release-reservations 0))


(defn- temp-dir
  []
  (let [f (File. "target" (str "test-pending-release-" (random-uuid)))
        _ (.mkdirs f)]
    (.getPath f)))


(defn- cleanup-dir!
  [dir]
  (let [f (File. dir)]
    (when (.isDirectory f)
      (doseq [child (.listFiles f)]
        (.delete child))
      (.delete f))))


(defn- lock-held?
  "True when the durable directory's lock is actually held: a fresh
   fs/lock! takes it (and releases what it took) only when nothing is."
  [dir]
  (let [result (try {:lock (fs/lock! dir)}
                    (catch Throwable _ :refused))]
    (if (= :refused result)
      true
      (do (try (fs/unlock! (:lock result))
               (catch Throwable _ nil))
          false))))


(defn- close-state-store!
  [state]
  (when-some [handle (get-in state [:repl :index-store])]
    (try (store/close! handle) (catch Throwable _ nil))))


;; =============================================================================
;; A composition whose stores fail their first close, so the swap path
;; records a real entry backed by a real kernel lock.
;; =============================================================================

(defn- failing-close
  "The store handle's close under `mode`: `:once` throws on the first call
   and delegates afterwards; `:always` never delegates."
  [mode handle close!]
  (let [failures (atom 0)]
    (fn []
      (let [n (swap! failures inc)]
        (if (or (= :always mode) (and (= :once mode) (= n 1)))
          (throw (ex-info "injected close failure"
                          {:dir (:durable-dir handle)}))
          (close!))))))


(defn- composition
  "`:once` fails a store's first close and succeeds every later one;
   `:always` never succeeds, so the entry is stuck past the retry bound."
  [mode]
  (let [open (fn [spec _opts]
               (let [handle (store/open spec)]
                 {:index-store
                  (assoc handle :close-fn
                         (failing-close mode handle (:close-fn handle)))}))]
    {:composition-spec? (fn [spec] (and (map? spec) (= :file (:type spec))))
     :open open
     :close-store! store/close!}))


(defn- boot
  [dir mode]
  (repl.main/boot {:index-store-spec {:type :file :dir dir}} (composition mode)))


(defn- swap-to
  [state spec]
  (repl.main/swap-store state (list spec)))


(deftest a-thrown-close-is-retried-by-the-next-swap-and-drops-out
  (reset-registry!)
  (let [dir-a (temp-dir)
        dir-b (temp-dir)
        state (boot dir-a :once)
        handle-a (get-in state [:repl :index-store])
        [state' text] (swap-to state (str "file:" dir-b))]
    (try
      (testing "a close that throws is recorded with its own operation "
        "and stated in the swap outcome"
        (is (contains? (entry-keys) handle-a)
            "the retired handle's entry is recorded")
        (is (= 1 (count (entry-keys))) "no other entry accumulates")
        (is (str/includes? (str text) "warning")
            "the outcome states the release the swap itself recorded")
        (is (lock-held? dir-a) "the injected failure left the real lock held"))
      (testing "the next swap retries the entry, drops it, and really "
        "releases the directory lock"
        (let [[state''] (swap-to state' "file:mem")]
          (close-state-store! state'')
          (is (not (contains? (entry-keys) handle-a))
              "the retried release is dropped from the registry")
          (is (not (lock-held? dir-a))
              "the lock is gone: a fresh lock attempt takes it")))
      (finally
        (reset-registry!)
        (cleanup-dir! dir-a)
        (cleanup-dir! dir-b)))))


(deftest an-entry-past-the-retry-bound-is-surfaced-not-discarded
  (reset-registry!)
  (let [dir-a (temp-dir)
        state (boot dir-a :always)
        handle-a (get-in state [:repl :index-store])
        ;; drive the swap path's retry four times against the stuck entry
        results (loop [state state, texts [], n 0]
                  (if (= n 4)
                    texts
                    (let [[state' text] (swap-to state "file:mem")]
                      (recur state' (conj texts (str text)) (inc n)))))]
    (try
      (testing "the stuck entry survives every retry"
        (is (contains? (entry-keys) handle-a))
        (is (= 1 (count (entry-keys)))
            "a repeated failure adds no second entry")
        (is (str/includes? (peek results) "warning")
            "the last outcome states the pending release")
        (testing "the exhausted count is stated once the bound is passed"
          (is (str/includes? (peek results) "past 3 failed retries"))))
      (finally
        (reset-registry!)
        (cleanup-dir! dir-a)))))


(deftest a-failed-open-keeps-its-pending-release-through-the-swap-path
  (reset-registry!)
  (let [dir-a (temp-dir)
        state (boot dir-a :once)
        ;; the failed swap's target carries a REAL lock the failed open
        ;; hands back as :pending-release
        dir-b (temp-dir)
        lock (fs/lock! dir-b)
        base (composition :once)
        refusing-open
        (assoc base
               :open (fn [spec opts]
                       (if (= (:dir spec) dir-b)
                         (throw (ex-info "injected open failure"
                                         {:dir dir-b
                                          :pending-release lock}))
                         ((:open base) spec opts))))
        state (assoc state :composition refusing-open)
        [state' text] (swap-to state (str "file:" dir-b))]
    (try
      (testing "the display path records the open's pending release"
        (is (str/includes? (str text) "Error") "the failure is still an error")
        (is (contains? (entry-keys) lock)
            "the lock's own release is recorded for retry")
        (is (lock-held? dir-b) "the lock is still really held"))
      (testing "the next swap retries the unlock and frees the directory"
        (let [[state''] (swap-to state' "file:mem")]
          (close-state-store! state''))
        (is (not (contains? (entry-keys) lock)))
        (is (not (lock-held? dir-b)) "the lock is released"))
      (finally
        (reset-registry!)
        (try (fs/unlock! lock) (catch Throwable _ nil))
        (cleanup-dir! dir-a)
        (cleanup-dir! dir-b)))))


(deftest a-hundred-distinct-permanent-failures-do-not-grow-the-registry-past-limit
  (reset-registry!)
  (let [record! @#'yin.repl.main/record-pending-release!
        retry! @#'yin.repl.main/retry-pending-stores!
        warning @#'yin.repl.main/pending-release-warning
        limit @#'yin.repl.main/pending-release-limit
        allow-close? (atom false)
        admitted (atom [])]
    (try
      (testing "100 distinct permanent failures never grow the registry past the limit"
        (doseq [i (range 100)]
          (let [k (keyword (str "perm-fail-" i))
                ok? (record! k (fn []
                                 (when-not @allow-close?
                                   (throw (ex-info "permanent failure" {:k k})))))]
            (when ok? (swap! admitted conj k))
            (retry!)
            (is (<= (count (entry-keys)) limit)
                "registry size never exceeds pending-release-limit")))
        (is (= limit (count (entry-keys))))
        (is (= limit (count @admitted)))
        (is (= [limit limit] (retry!))
            "final retry sees only the bounded admitted entries, all past threshold")
        (let [w (warning)]
          (is (str/includes? (str w) (str "registry limit (" limit ") reached"))
              "warning reports the registry limit")
          (is (str/includes? (str w) (str (- 100 limit) " additional release(s) refused"))
              "warning reports refused admissions")))
      (testing "swap-store refuses to switch while the registry is at the limit"
        (let [dir-a (temp-dir)
              state (boot dir-a :once)]
          (try
            (let [[state' text] (swap-to state "file:mem")]
              (is (identical? state state')
                  "swap-store does not replace the store while at the limit")
              (is (str/includes? (str text) "Error: cannot switch index store"))
              (is (str/includes? (str text) "registry limit"))
              (is (= limit (count (entry-keys)))))
            (finally
              (close-state-store! state)
              (cleanup-dir! dir-a)))))
      (testing "existing admitted entries remain retryable and clear the warning once they succeed"
        (reset! allow-close? true)
        (is (= [0 0] (retry!)))
        (is (empty? (entry-keys)))
        (is (nil? (warning))))
      (finally
        (reset-registry!)))))


(deftest a-retry-pass-with-concurrent-mutation-never-reruns-a-release
  (reset-registry!)
  (let [record! @#'yin.repl.main/record-pending-release!
        retry! @#'yin.repl.main/retry-pending-stores!]
    (try
      (testing "mutating the registry inside a release callback never re-runs the callback"
        (let [calls-a (atom 0)
              calls-b (atom 0)
              added-key :concurrent-inside-callback]
          (record! :k-a (fn []
                          (swap! calls-a inc)
                          ;; Directly mutate the registry during the retry pass;
                          ;; if releases ran inside swap!, CAS retry would re-run :k-a.
                          (record! added-key (fn [] nil))
                          nil))
          (record! :k-b (fn []
                          (swap! calls-b inc)
                          (throw (ex-info "still failing" {}))))
          (retry!)
          (is (= 1 @calls-a) ":k-a ran exactly once despite concurrent registry mutation")
          (is (= 1 @calls-b) ":k-b ran exactly once despite concurrent registry mutation")
          (is (not (contains? (entry-keys) :k-a)) "succeeded entry was dropped")
          (is (contains? (entry-keys) :k-b) "failed entry stayed recorded")
          (is (contains? (entry-keys) added-key) "concurrently added entry was preserved")))
      (reset-registry!)
      (testing "concurrent thread mutation during a slow retry pass never re-runs releases and preserves consistency"
        (let [entered (promise)
              mutated (promise)
              calls (atom 0)
              removed-calls (atom 0)]
          (record! :slow-k (fn []
                             (swap! calls inc)
                             (deliver entered true)
                             @mutated
                             nil))
          (record! :removed-during-pass (fn []
                                          (swap! removed-calls inc)
                                          (throw (ex-info "fails" {}))))
          (let [retry-fut (future (retry!))]
            @entered
            ;; Concurrently add one key and remove :removed-during-pass while retry! is mid-pass.
            (swap! @(registry-atom) dissoc :removed-during-pass)
            (record! :added-by-other-thread (fn [] nil))
            (deliver mutated true)
            @retry-fut)
          (is (= 1 @calls) ":slow-k executed once despite concurrent thread mutation")
          (is (<= @removed-calls 1) ":removed-during-pass ran at most once")
          (is (not (contains? (entry-keys) :slow-k)))
          (is (not (contains? (entry-keys) :removed-during-pass))
              "concurrently removed key was not resurrected as a ghost entry")
          (is (contains? (entry-keys) :added-by-other-thread))))
      (reset-registry!)
      (testing "two concurrent retry-pending-stores! calls serialize so a succeeding release runs once"
        (let [entered (promise)
              proceed (promise)
              calls (atom 0)]
          (record! :once-only (fn []
                                (swap! calls inc)
                                (deliver entered true)
                                @proceed
                                nil))
          (let [f1 (future (retry!))
                _ @entered
                f2 (future (retry!))]
            (Thread/sleep 20)
            (deliver proceed true)
            @f1
            @f2)
          (is (= 1 @calls) "serialized retry passes ran the release exactly once")
          (is (empty? (entry-keys)))))
      (finally
        (reset-registry!)))))


(deftest a-full-registry-never-strands-a-real-lock-acquired-by-boot
  (reset-registry!)
  (let [record! @#'yin.repl.main/record-pending-release!
        retry! @#'yin.repl.main/retry-pending-stores!
        warning @#'yin.repl.main/pending-release-warning
        limit @#'yin.repl.main/pending-release-limit
        reservations-atom @#'yin.repl.main/pending-release-reservations
        fill-permanent! (fn [n]
                          (doseq [i (range n)]
                            (record! (keyword (str "boot-full-perm-" i))
                                     (fn []
                                       (throw (ex-info "permanent failure"
                                                       {:i i}))))))]
    (try
      (testing "full registry + boot acquiring a real lock that throws :pending-release tracks and later unlocks it"
        (fill-permanent! limit)
        (is (= limit (count (entry-keys))))
        (let [dir-9 (temp-dir)
              dir-host (temp-dir)
              acquired (atom nil)
              thrown (atom nil)
              boot-comp {:composition-spec? (fn [spec]
                                              (and (map? spec) (= :file (:type spec))))
                         :open (fn [spec _opts]
                                 (let [lock (fs/lock! (:dir spec))]
                                   (reset! acquired lock)
                                   (throw (ex-info "injected boot failure"
                                                   {:dir (:dir spec)
                                                    :pending-release lock}))))}]
          (try
            (try
              (repl.main/boot {:index-store-spec {:type :file :dir dir-9}} boot-comp)
              (catch Throwable e
                (reset! thrown e)))
            (let [lock @acquired]
              (is (some? @thrown) "boot still propagates the open failure")
              (is (some? lock) "boot's composition acquired a real directory lock")
              (is (identical? lock (:pending-release (ex-data @thrown))))
              (is (contains? (entry-keys) lock)
                  "the 9th acquired lock is tracked in the registry instead of stranded")
              (is (lock-held? dir-9) "the real directory lock is still held before retry")
              (is (= (inc limit) (count (entry-keys)))
                  "emergency entry is retained past the soft limit")
              (is (= 0 @reservations-atom) "no slot reservation leaked")
              (let [w (str (warning))]
                (is (str/includes? w (str "registry limit (" limit ") reached")))
                (is (str/includes? w "1 emergency release(s) tracked beyond limit")))
              (testing "a subsequent swap-store retries and releases the 9th lock while still refusing the switch"
                (let [host-state (boot dir-host :once)]
                  (try
                    (let [[state' text] (swap-to host-state "mem")]
                      (is (identical? host-state state')
                          "swap-store still refuses while the 8 permanent failures remain")
                      (is (str/includes? (str text) "Error: cannot switch index store"))
                      (is (not (contains? (entry-keys) lock))
                          "the 9th lock's retry succeeded and dropped out of the registry")
                      (is (not (lock-held? dir-9))
                          "the 9th directory lock was actually released")
                      (is (= limit (count (entry-keys)))))
                    (finally
                      (close-state-store! host-state)
                      (close-state-store! host-state))))))
            (finally
              (when-some [lock @acquired]
                (try (fs/unlock! lock) (catch Throwable _ nil)))
              (cleanup-dir! dir-9)
              (cleanup-dir! dir-host)))))
      (reset-registry!)
      (testing "full registry + boot post-open create-state failure with throwing close tracks the handle"
        (fill-permanent! limit)
        (let [dir-10 (temp-dir)
              opened-handle (atom nil)
              base (composition :once)
              recording-comp (assoc base
                                    :open (fn [spec opts]
                                            (let [opened ((:open base) spec opts)]
                                              (reset! opened-handle (:index-store opened))
                                              opened)))
              thrown (atom nil)]
          (try
            (try
              (repl.main/boot {:index-store-spec {:type :file :dir dir-10}
                               :vm-type :unknown-vm-for-pending-release-test}
                              recording-comp)
              (catch Throwable e
                (reset! thrown e)))
            (let [h @opened-handle]
              (is (some? @thrown) "boot rethrows the create-state failure")
              (is (some? h) "composition opened a real handle before create-state threw")
              (is (contains? (entry-keys) h)
                  "failed release-store! in boot tracks the acquired handle even when full")
              (is (lock-held? dir-10) "real directory lock is still held before retry")
              (is (= 0 @reservations-atom))
              (retry!)
              (is (not (contains? (entry-keys) h)))
              (is (not (lock-held? dir-10))
                  "subsequent retry closes the handle and releases the directory lock"))
            (finally
              (when-some [h @opened-handle]
                (try (store/close! h) (catch Throwable _ nil)))
              (cleanup-dir! dir-10)))))
      (finally
        (reset-registry!)))))


(deftest concurrent-swap-store-pairs-at-limit-minus-one-reserve-slots-and-strand-neither-handle
  (reset-registry!)
  (let [record! @#'yin.repl.main/record-pending-release!
        retry! @#'yin.repl.main/retry-pending-stores!
        limit @#'yin.repl.main/pending-release-limit
        reservations-atom @#'yin.repl.main/pending-release-reservations
        fill-to-limit-minus-one! (fn []
                                   (doseq [i (range (dec limit))]
                                     (record! (keyword (str "slot-perm-" i))
                                              (fn []
                                                (throw (ex-info "permanent failure"
                                                                {:i i}))))))]
    (try
      (testing "an in-flight swap-store at limit-1 reserves the final slot across cleanup so a concurrent swap-store refuses before opening"
        (let [dir-1 (temp-dir)
              dir-2 (temp-dir)
              entered-close (promise)
              proceed-close (promise)
              slow-once-comp
              {:composition-spec? (fn [spec] (and (map? spec) (= :file (:type spec))))
               :open (fn [spec _opts]
                       (let [handle (store/open spec)
                             real-close (:close-fn handle)
                             calls (atom 0)]
                         {:index-store
                          (assoc handle :close-fn
                                 (fn []
                                   (if (= 1 (swap! calls inc))
                                     (do (deliver entered-close true)
                                         @proceed-close
                                         (throw (ex-info "injected slow close failure"
                                                         {:dir (:durable-dir handle)})))
                                     (real-close))))}))
               :close-store! store/close!}
              state-1 (repl.main/boot {:index-store-spec {:type :file :dir dir-1}}
                                      slow-once-comp)
              handle-1 (get-in state-1 [:repl :index-store])
              state-2 (boot dir-2 :once)
              handle-2 (get-in state-2 [:repl :index-store])]
          (try
            (fill-to-limit-minus-one!)
            (is (= (dec limit) (count (entry-keys))))
            (let [f1 (future (swap-to state-1 "mem"))]
              (is (= true (deref entered-close 5000 :timeout))
                  "first swap reached release-store! cleanup")
              (is (= 1 @reservations-atom)
                  "the in-flight swap holds the last capacity slot as a reservation")
              (let [[state-2' text-2] (swap-to state-2 "mem")]
                (is (identical? state-2 state-2')
                    "the second concurrent swap is refused while the slot is reserved")
                (is (str/includes? (str text-2) "Error: cannot switch index store"))
                (is (str/includes? (str text-2) "in-flight"))
                (is (str/includes? (str text-2) (str "registry limit (" limit ")")))
                (is (lock-held? dir-2)
                    "the refused swap kept ownership of its own live store"))
              (deliver proceed-close true)
              (let [[state-1' text-1] (deref f1 5000 [state-1 "timeout"])]
                (close-state-store! state-1')
                (is (str/includes? (str text-1) "warning"))
                (is (= limit (count (entry-keys)))
                    "registry reached exactly limit without oversubscription")
                (is (= 0 @reservations-atom)
                    "converted reservation was released atomically")
                (is (contains? (entry-keys) handle-1)
                    "first swap's failed close converted its reservation into a tracked entry")
                (is (not (contains? (entry-keys) handle-2)))
                (is (lock-held? dir-1))
                (retry!)
                (is (not (contains? (entry-keys) handle-1)))
                (is (not (lock-held? dir-1))
                    "first handle's lock releases cleanly on retry")))
            (finally
              (deliver proceed-close true)
              (close-state-store! state-1)
              ;; state-2 uses :once failing close; call close twice (first throws, second releases)
              (close-state-store! state-2)
              (close-state-store! state-2)
              (is (not (lock-held? dir-2))
                  "second state's handle remained owned and closes cleanly")
              (cleanup-dir! dir-1)
              (cleanup-dir! dir-2)))))
      (reset-registry!)
      (testing "reservation spans open too and is returned when a swap succeeds cleanly"
        (let [dir-1 (temp-dir)
              dir-2 (temp-dir)
              dir-3 (temp-dir)
              entered-open (promise)
              proceed-open (promise)
              base-clean {:composition-spec? (fn [spec]
                                               (and (map? spec) (= :file (:type spec))))
                          :open (fn [spec _opts]
                                  (when (= (:dir spec) dir-3)
                                    (deliver entered-open true)
                                    @proceed-open)
                                  {:index-store (store/open spec)})
                          :close-store! store/close!}
              state-1 (repl.main/boot {:index-store-spec {:type :file :dir dir-1}}
                                      base-clean)
              state-2 (repl.main/boot {:index-store-spec {:type :file :dir dir-2}}
                                      base-clean)]
          (try
            (fill-to-limit-minus-one!)
            (let [f1 (future (swap-to state-1 (str "file:" dir-3)))]
              (is (= true (deref entered-open 5000 :timeout))
                  "first swap reached composition open")
              (is (= 1 @reservations-atom)
                  "slot is already reserved before open completes")
              (let [[state-2-refused text-refused] (swap-to state-2 "mem")]
                (is (identical? state-2 state-2-refused)
                    "concurrent swap during open is refused at limit-1")
                (is (str/includes? (str text-refused) "Error: cannot switch index store")))
              (deliver proceed-open true)
              (let [[state-1' _] (deref f1 5000 [state-1 "timeout"])]
                (close-state-store! state-1')
                (is (= 0 @reservations-atom)
                    "clean swap returned its unused reservation")
                (is (= (dec limit) (count (entry-keys))))
                (is (not (lock-held? dir-1)))
                (let [[state-2' _] (swap-to state-2 "mem")]
                  (close-state-store! state-2')
                  (is (not (identical? state-2 state-2'))
                      "once the reservation was released, the next swap succeeds")
                  (is (not (lock-held? dir-2)))
                  (is (= 0 @reservations-atom)))))
            (finally
              (deliver proceed-open true)
              (close-state-store! state-1)
              (close-state-store! state-2)
              (cleanup-dir! dir-1)
              (cleanup-dir! dir-2)
              (cleanup-dir! dir-3)))))
      (reset-registry!)
      (testing "an in-flight boot at limit-1 reserves the final slot so a concurrent swap-store refuses until boot settles"
        (let [dir-boot (temp-dir)
              dir-swap (temp-dir)
              entered-boot (promise)
              proceed-boot (promise)
              acquired-lock (atom nil)
              slow-boot-comp {:composition-spec? (fn [spec]
                                                   (and (map? spec) (= :file (:type spec))))
                              :open (fn [spec _opts]
                                      (deliver entered-boot true)
                                      @proceed-boot
                                      (let [lock (fs/lock! (:dir spec))]
                                        (reset! acquired-lock lock)
                                        (throw (ex-info "injected boot failure"
                                                        {:dir (:dir spec)
                                                         :pending-release lock}))))}
              state-swap (boot dir-swap :once)]
          (try
            (fill-to-limit-minus-one!)
            (let [boot-fut (future
                             (try
                               (repl.main/boot {:index-store-spec {:type :file :dir dir-boot}}
                                               slow-boot-comp)
                               (catch Throwable e e)))]
              (is (= true (deref entered-boot 5000 :timeout)))
              (is (= 1 @reservations-atom)
                  "boot holds the final slot reservation while open is in flight")
              (let [[state-swap' text-swap] (swap-to state-swap "mem")]
                (is (identical? state-swap state-swap')
                    "concurrent swap-store refuses while boot holds the last slot")
                (is (str/includes? (str text-swap) "Error: cannot switch index store"))
                (is (str/includes? (str text-swap) "in-flight")))
              (deliver proceed-boot true)
              (let [ex (deref boot-fut 5000 nil)
                    lock @acquired-lock]
                (is (some? ex))
                (is (some? lock))
                (is (= 0 @reservations-atom))
                (is (= limit (count (entry-keys)))
                    "boot's failed open converted its reservation into entry #limit")
                (is (contains? (entry-keys) lock))
                (is (lock-held? dir-boot))
                (retry!)
                (is (not (contains? (entry-keys) lock)))
                (is (not (lock-held? dir-boot)))))
            (finally
              (deliver proceed-boot true)
              (when-some [lock @acquired-lock]
                (try (fs/unlock! lock) (catch Throwable _ nil)))
              (close-state-store! state-swap)
              (close-state-store! state-swap)
              (cleanup-dir! dir-boot)
              (cleanup-dir! dir-swap)))))
      (reset-registry!)
      (testing "simultaneous racing swap-store pair at limit-1 never exceeds limit or strands either handle"
        (let [dir-1 (temp-dir)
              dir-2 (temp-dir)
              allow-close? (atom false)
              controlled-comp
              {:composition-spec? (fn [spec] (and (map? spec) (= :file (:type spec))))
               :open (fn [spec _opts]
                       (let [handle (store/open spec)
                             real-close (:close-fn handle)]
                         {:index-store
                          (assoc handle :close-fn
                                 (fn []
                                   (if @allow-close?
                                     (real-close)
                                     (throw (ex-info "controlled close failure"
                                                     {:dir (:durable-dir handle)})))))}))
               :close-store! store/close!}
              state-1 (repl.main/boot {:index-store-spec {:type :file :dir dir-1}}
                                      controlled-comp)
              state-2 (repl.main/boot {:index-store-spec {:type :file :dir dir-2}}
                                      controlled-comp)
              handle-1 (get-in state-1 [:repl :index-store])
              handle-2 (get-in state-2 [:repl :index-store])
              ready (CountDownLatch. 2)
              go (CountDownLatch. 1)]
          (try
            (fill-to-limit-minus-one!)
            (let [run-swap (fn [st]
                             (future
                               (.countDown ready)
                               (.await go)
                               (swap-to st "mem")))
                  f1 (run-swap state-1)
                  f2 (run-swap state-2)]
              (.await ready)
              (.countDown go)
              (let [[s1' t1] (deref f1 5000 [state-1 "timeout"])
                    [s2' t2] (deref f2 5000 [state-2 "timeout"])
                    swapped-1? (not (identical? state-1 s1'))
                    swapped-2? (not (identical? state-2 s2'))]
                (close-state-store! s1')
                (close-state-store! s2')
                (is (= 0 @reservations-atom))
                (is (<= (count (entry-keys)) limit)
                    "concurrent swaps at limit-1 never exceed pending-release-limit")
                (is (= 1 (count (filter true? [swapped-1? swapped-2?])))
                    "exactly one swap claims the last slot; the other refuses")
                (if swapped-1?
                  (do (is (contains? (entry-keys) handle-1))
                      (is (str/includes? (str t2) "Error: cannot switch index store")))
                  (do (is (contains? (entry-keys) handle-2))
                      (is (str/includes? (str t1) "Error: cannot switch index store"))))
                (reset! allow-close? true)
                (retry!)
                (is (not (contains? (entry-keys) handle-1)))
                (is (not (contains? (entry-keys) handle-2)))))
            (finally
              (reset! allow-close? true)
              (close-state-store! state-1)
              (close-state-store! state-2)
              (is (not (lock-held? dir-1)))
              (is (not (lock-held? dir-2)))
              (cleanup-dir! dir-1)
              (cleanup-dir! dir-2)))))
      (finally
        (reset-registry!)))))


(deftest a-retry-outcome-is-applied-only-to-its-entry-generation
  (reset-registry!)
  (let [record! @#'yin.repl.main/record-pending-release!
        retry! @#'yin.repl.main/retry-pending-stores!]
    (try
      (testing "a succeeding stale callback does not delete a replacement reinserted under the same key"
        (let [entered (promise)
              proceed (promise)
              old-calls (atom 0)
              replacement-calls (atom 0)
              key :reused-key]
          (record! key (fn []
                         (swap! old-calls inc)
                         (deliver entered true)
                         @proceed
                         nil))
          (let [gen-1 (:gen (get (deref @(registry-atom)) key))
                retry-fut (future (retry!))]
            @entered
            (swap! @(registry-atom) dissoc key)
            (record! key (fn []
                           (swap! replacement-calls inc)
                           nil))
            (let [gen-2 (:gen (get (deref @(registry-atom)) key))]
              (is (and (integer? gen-1) (integer? gen-2) (< gen-1 gen-2))
                  "replacement entry receives a newer generation")
              (deliver proceed true)
              (is (= [1 0] @retry-fut)
                  "retry pass reports the surviving replacement entry")
              (is (= 1 @old-calls) "old callback executed once")
              (is (= 0 @replacement-calls)
                  "replacement callback was not invoked by the old pass")
              (is (contains? (entry-keys) key)
                  "replacement stays tracked after the old callback succeeds")
              (is (= gen-2 (:gen (get (deref @(registry-atom)) key)))
                  "surviving entry is the replacement generation")
              (is (= 0 (:failures (get (deref @(registry-atom)) key)))
                  "replacement failure count is untouched")
              (is (= [0 0] (retry!))
                  "a subsequent retry pass invokes and drains the replacement")
              (is (= 1 @replacement-calls))
              (is (not (contains? (entry-keys) key)))))))
      (reset-registry!)
      (testing "a failing stale callback does not increment :failures on a replacement under the same key"
        (let [entered (promise)
              proceed (promise)
              old-calls (atom 0)
              replacement-calls (atom 0)
              key :reused-key-fail]
          (record! key (fn []
                         (swap! old-calls inc)
                         (deliver entered true)
                         @proceed
                         (throw (ex-info "stale close failure" {}))))
          (let [retry-fut (future (retry!))]
            @entered
            (swap! @(registry-atom) dissoc key)
            (record! key (fn []
                           (swap! replacement-calls inc)
                           (throw (ex-info "replacement failure" {}))))
            (deliver proceed true)
            @retry-fut
            (is (= 1 @old-calls))
            (is (= 0 @replacement-calls))
            (is (contains? (entry-keys) key))
            (is (= 0 (:failures (get (deref @(registry-atom)) key)))
                "stale failure did not increment the replacement's failure count")
            (retry!)
            (is (= 1 @replacement-calls))
            (is (= 1 (:failures (get (deref @(registry-atom)) key)))
                "subsequent pass increments only the replacement's own failure"))))
      (finally
        (reset-registry!)))))
