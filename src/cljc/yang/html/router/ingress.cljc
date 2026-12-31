(ns yang.html.router.ingress
  "Pure Mode 1 complete-history lineage/occurrence indexing & ingress routing
   for `yang.html.router` (`yang.html.md` §4.2/§4.3): `:dao.star/*` fact
   constructors, verbatim `dao.star.facts` index folding, token resolution,
   HTTP path classification, and router forward-outcome recording.

   Pure, portable `.cljc` (CLJ, CLJS, CLJD, Jolt) middle namespace:
   `yang.html.router -> yang.html.router.ingress -> yang.html.router.request`;
   requires nothing from `yang.html.router`.
   - Zero `atom`, `volatile!`, `array-map`, callbacks, or blocking socket I/O.
   - Total functions: malformed or forged inputs return deterministic
     classifications and never throw.

   Specification authorities:
   - docs/design/yang.html.md (`html-2` gate, §4.2, §4.3)
   - docs/design/dao.star.v3.md (Mode 1 complete-history facts)

   Public surface: exactly 10 `defn`s (`root-fact`, `consumption-fact`,
   `ended-fact`, `export-fact`, `fold-fact`, `fold-facts`, `resolve-token`,
   `classify-path`, `route-ingress`, `apply-router-forward-outcome`) plus the
   shared `empty-facts-index` value; `non-empty-str?` stays private."
  (:require [clojure.string :as str]
            [yang.html.wire :as wire]
            [yang.html.router.request :as request]))


;; =============================================================================
;; Compatible `:dao.star/*` Fact Constructors, Index Folding & Path Classifier
;; =============================================================================


(defn root-fact
  "Canonical Mode 1 root fact compatible with `dao.star.facts/root`."
  [lineage]
  {:dao.star/lineage lineage :dao.star/occurrence lineage})


(defn consumption-fact
  "Canonical Mode 1 consumption fact compatible with `dao.star.facts/consumption`."
  [lineage successor predecessor]
  {:dao.star/lineage lineage
   :dao.star/occurrence successor
   :dao.star/predecessor predecessor})


(defn ended-fact
  "Canonical Mode 1 ended fact compatible with `dao.star.facts/ended`."
  [lineage reason]
  {:dao.star/lineage lineage :dao.star/ended reason})


(defn export-fact
  "Canonical Mode 2 export fact compatible with `dao.star.facts/export`."
  [lineage occurrence address custody-occurrence modules]
  {:dao.star/lineage lineage
   :dao.star/occurrence occurrence
   :dao.star/export address
   :dao.star/custody-occurrence custody-occurrence
   :dao.star/modules modules})


(def empty-facts-index
  "Empty Mode 1 lineage/occurrence index matching `dao.star.facts/empty-index`."
  {:occurrence {}
   :current {}
   :ended #{}
   :leases {}})


(defn- non-empty-str?
  [x]
  (and (string? x) (not (empty? x))))


(defn fold-fact
  "Pure Mode 1 fold matching `dao.star.facts/index-step` verbatim (handles root,
   consumption, ended, Mode 2 export, and `:dao.lease/accepted` / `:dao.lease/lapsed`)."
  [index fact]
  (if-not (map? fact)
    index
    (let [ks (set (keys fact))
          lineage (:dao.star/lineage fact)
          occ (:dao.star/occurrence fact)
          pred (:dao.star/predecessor fact)
          ended-reason (:dao.star/ended fact)]
      (cond
        ;; Root fact: {:dao.star/lineage S :dao.star/occurrence S}
        (and (= ks #{:dao.star/lineage :dao.star/occurrence})
             (non-empty-str? lineage)
             (= lineage occ))
        (if (contains? (:current index) lineage)
          index
          (-> index
              (assoc-in [:current lineage] lineage)
              (assoc-in [:occurrence lineage] lineage)))

        ;; Consumption fact
        (and (= ks #{:dao.star/lineage :dao.star/occurrence :dao.star/predecessor})
             (non-empty-str? lineage)
             (non-empty-str? occ)
             (non-empty-str? pred)
             (not= occ pred))
        (if (and (= pred (get-in index [:current lineage]))
                 (not (contains? (:occurrence index) occ)))
          (-> index
              (assoc-in [:current lineage] occ)
              (assoc-in [:occurrence occ] lineage))
          index)

        ;; Mode 2 export fact (leaves occurrence/current index unchanged, matching dao.star.facts)
        (and (= ks #{:dao.star/lineage :dao.star/occurrence :dao.star/export
                     :dao.star/custody-occurrence :dao.star/modules})
             (non-empty-str? lineage)
             (non-empty-str? occ)
             (non-empty-str? (:dao.star/custody-occurrence fact)))
        index

        ;; Ended fact
        (and (= ks #{:dao.star/lineage :dao.star/ended})
             (non-empty-str? lineage)
             (keyword? ended-reason))
        (update index :ended conj lineage)

        ;; Lineage lease granted
        (and (= :dao.lease/accepted (:dao.lease/status fact))
             (map? (:dao.lease/subject fact))
             (non-empty-str? (get-in fact [:dao.lease/subject :dao.star/lineage]))
             (some? (:dao.lease/lease fact)))
        (assoc-in index [:leases (:dao.lease/lease fact)]
                  (get-in fact [:dao.lease/subject :dao.star/lineage]))

        ;; Lineage lease lapsed
        (= :dao.lease/lapsed (:dao.lease/status fact))
        (if-let [s (get-in index [:leases (:dao.lease/lease fact)])]
          (update index :ended conj s)
          index)

        :else index))))


(defn fold-facts
  "Rebuild the complete-history occurrence/lineage index from a sequence of facts."
  [facts]
  (reduce fold-fact empty-facts-index facts))


(defn resolve-token
  "Resolve `token` against `index` (matching `dao.star.facts/resolve-token`)."
  [index token]
  (if-let [s (get-in index [:occurrence token])]
    (cond
      (contains? (:ended index) s) {:kind :ended :lineage s}
      (= token (get-in index [:current s])) {:kind :current :lineage s}
      :else {:kind :consumed :lineage s})
    {:kind :unknown}))


(defn classify-path
  "Classify an HTTP path under a Mode 1 complete-history facts index per `yang.html.md` §4.2:
   - `/` (or `mount-path`) -> `{:kind :begin}`
   - `/s/<tok>` live -> `{:kind :subscribe :lineage S :token tok}`
   - `/s/<tok>` ended/unknown -> `{:kind :stale-subscribe :token tok}`
   - `/k/<tok>` current -> `{:kind :input :lineage S :token tok}`
   - `/k/<tok>` consumed -> `{:kind :stale :lineage S :token tok}`
   - `/k/<tok>` ended/unknown -> `{:kind :begin :token tok}`
   - anything else -> `{:kind :unrouted}`."
  ([index path] (classify-path index path "/"))
  ([index path mount-path]
   (cond
     (not (string? path)) {:kind :unrouted}
     (= mount-path path) {:kind :begin}
     :else
     (if-let [[_ head raw-tok] (re-matches #"/(s|k)/([^/]+)" path)]
       (let [token (wire/percent-decode raw-tok)]
         (if (or (nil? token) (str/blank? token) (request/contains-ascii-control? token))
           {:kind :malformed}
           (let [tok (resolve-token index token)]
             (case head
               "s" (if (contains? #{:ended :unknown} (:kind tok))
                     {:kind :stale-subscribe :token token}
                     {:kind :subscribe :lineage (:lineage tok) :token token})
               "k" (case (:kind tok)
                     :current {:kind :input :lineage (:lineage tok) :token token}
                     :consumed {:kind :stale :lineage (:lineage tok) :token token}
                     {:kind :begin :token token})))))
       {:kind :unrouted}))))


(defn route-ingress
  "Pure Mode 1 complete-history ingress router step:
   1. Folds drained `session-facts` and `lease-facts` into `:facts-index` BEFORE
      classifying `http-events` (guaranteeing just-published tokens are never
      misclassified as unknown).
   2. Classifies each `:http/request` in ingress order via `classify-path`,
      returning route commands (`:kind` in #{:begin :subscribe :stale-subscribe
      :input :stale :unrouted :malformed}) and forwarding terminal events
      (`:http/ended` / `:http/closed`) only for exchanges recorded in `:routes`."
  [router-state session-facts lease-facts http-events]
  (let [mount-path (or (:mount-path router-state) "/")
        idx1 (reduce fold-fact (or (:facts-index router-state) empty-facts-index) session-facts)
        idx2 (reduce fold-fact idx1 lease-facts)
        init-routes (or (:routes router-state) {})]
    (reduce
      (fn [acc ev]
        (if-not (map? ev)
          acc
          (let [x (:http/exchange ev)]
            (case (:http/event ev)
              :http/request
              (let [raw-path (or (:http/path ev) (:path ev))
                    [path _] (request/split-path-and-query raw-path (:http/query ev) false)
                    c (classify-path idx2 path mount-path)]
                (update acc :commands conj
                        (assoc c :exchange x :event ev)))

              (:http/ended :http/closed)
              (if-let [target (get-in acc [:router :routes x])]
                (-> acc
                    (update-in [:router :routes] dissoc x)
                    (update :commands conj {:kind :terminal
                                            :target target
                                            :exchange x
                                            :event ev}))
                acc)

              acc))))
      {:router (assoc router-state :facts-index idx2 :routes init-routes)
       :commands []}
      http-events)))


(defn apply-router-forward-outcome
  "Router failed-forward loss (`yang.html.md` §4.3): record a route for
   `exchange -> target` ONLY when forwarding returned `:dao.stream/ok`. A
   non-ok forward is silent loss and records no route so the exchange lapses
   by silence."
  [router-state exchange target append-outcome]
  (if (= :dao.stream/ok (:dao.stream/outcome append-outcome))
    (assoc-in router-state [:routes exchange] target)
    (update router-state :routes dissoc exchange)))
