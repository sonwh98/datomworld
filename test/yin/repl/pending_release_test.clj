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
  (:import (java.io File)))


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
  (reset! @#'yin.repl.main/pending-release-overflow 0))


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
