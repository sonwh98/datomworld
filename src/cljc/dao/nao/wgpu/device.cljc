(ns dao.nao.wgpu.device
  "Selection validation, admission defaults and internals for the host-local
   GPU stream composition defined in dao.nao.wgpu.

   Default :local/wgpu-facts admission is evict-oldest with at most 64 entries,
   524288 retained payload bytes, 131072 bytes per fact and 4096 bytes per
   diagnostic. Sizes are canonical CBOR bytes, including the fact envelope.
   An override declares :max-fact-bytes and :max-diagnostic-bytes using the
   same units. The caller owns that stream's retention and any rotation."
  (:require [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]))


(defn- ok?
  [result]
  (= :dao.stream/ok (:dao.stream/outcome result)))


(defn- bounded-natural?
  [value]
  (and (integer? value) (<= 0 value 9007199254740991)))


(defn- valid-facts?
  [facts]
  (and (map? facts)
       (let [{:keys [reader writer admission]} facts]
         (and (stream/reader? reader)
              (stream/writer? writer)
              (boundary/valid-admission? admission)))))


(defn- valid-budgets?
  [budgets]
  (and (map? budgets)
       (every? (fn [[k n]]
                 (case k
                   (:device-bytes :readback-bytes) (or (word/pair? n) (bounded-natural? n))
                   (:max-in-flight :max-resources) (and (word/u32? n) (pos? n))
                   false))
               budgets)))


(defn ^:no-doc valid-selection?
  [{:keys [backend surfaces surface] :as selection}]
  (and (#{:mock :webgpu :wgpu-rs :headless} backend)
       (every? (fn [[k v]]
                 (case k
                   :backend true
                   :power (#{:high-performance :low-power} v)
                   :surface (keyword? v)
                   :surfaces (and (map? v) (every? keyword? (keys v))
                                  (every? some? (vals v)))
                   :features (and (set? v) (every? keyword? v))
                   :limits (and (map? v) (every? keyword? (keys v))
                                (every? bounded-natural? (vals v)))
                   :facts (valid-facts? v)
                   :imports (map? v)
                   :budgets (valid-budgets? v)
                   false))
               selection)
       (if (= :headless backend)
         (and (nil? surface) (empty? surfaces))
         (or (nil? surface) (contains? surfaces surface)))))
