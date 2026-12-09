(ns dao.space.dql
  "Run one Datalog query over datoms stored in a dao.jing content store, from
   the command line.  The tool composes the layers below an application: the
   content well (`dao.jing`) names bytes by hash, the current-state
   interpreter (`dao.space.query/current` over `relation`) turns a datom
   vector into a database value, and `dao.space.query/q` answers the query.

   The snapshot value under the address is interpreted generically:

   - a datom vector ([e a v t x] rows, canonical d5) is used as-is;
   - `{:datoms [...]}` contributes its :datoms;
   - a `dao.space.index` covered-index manifest (`{:indexes {:eavt ...}
     :count n :branching-factor n}`) is walked through `dao.space.index/read-datoms`.

   Anything else (application-shaped maps like tt-cosmetics' catalog) is not
   a database value and is refused -- the interpreter that produced it owns
   the meaning; this tool refuses rather than guesses.

   Run from the repository root:

     clojure -M -m dao.space.dql --dir build/peer-1 --head HEAD --query '[:find ?n ?p :where [?e :item/name ?n] [?e :item/price ?p]]'

   Options:
     --dir PATH     the dao.jing content log's directory (reads
                    PATH/content.jing, the dao.space.store layout)
     --log PATH     the content log file itself (overrides --dir; use it
                    for other layouts, e.g. a dao.jing.dht peer's own log)
     --head FILE    a pointer file holding {:address ...} or {:version 1
                    :manifest ...} (resolved relative to --dir when not found
                    directly)
     --address KEY  the content address itself (overrides --head; strings
                    starting with `:` are read as keywords)
     --file PATH    plain EDN snapshot file instead of a jing store
     --query EDN    the Datalog query vector [:find ... :where [...]]
     --in EDN       an optional vector of extra query inputs after $"
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [dao.jing :as jing]
            [dao.jing.file :as jing-file]
            [dao.space.index :as dao.index]
            [dao.space.query :as query]))


(defn- usage
  []
  (str "usage: clojure -M -m dao.space.dql (--dir PATH (--head FILE | --address KEY)
                                 | --file PATH) --query EDN [--in EDN]

  Run one Datalog query over datoms stored on a dao.jing content store.
  The snapshot under the address must be a datom vector, {:datoms [...]},
  or a dao.space.index covered-index manifest: the well gives back bytes;
  this tool interprets them as canonical d5 current state and answers the
  query.  Application-shaped values are refused: meaning belongs to the
  interpreter that produced them."))


(defn- opts
  [args]
  (loop [as args
         acc {}]
    (if (empty? as)
      acc
      (let [a (first as)]
        (cond
          (= a "--help") (do (println (usage)) (System/exit 0))
          (= a "--dir") (recur (nnext as) (assoc acc :dir (second as)))
          (= a "--log") (recur (nnext as) (assoc acc :log (second as)))
          (= a "--head") (recur (nnext as) (assoc acc :head (second as)))
          (= a "--address") (recur (nnext as) (assoc acc :address (second as)))
          (= a "--file") (recur (nnext as) (assoc acc :file (second as)))
          (= a "--query") (recur (nnext as) (assoc acc :query (second as)))
          (= a "--in") (recur (nnext as) (assoc acc :in (second as)))
          :else (throw (ex-info (str "unknown argument " (pr-str a) "\n" (usage)) {})))))))


(defn- require-arg
  [o k label]
  (when-not (get o k)
    (throw (ex-info (str "missing --" label "\n" (usage)) {}))))


(defn- parse-address
  [address]
  (cond
    (nil? address) nil
    (and (string? address) (str/starts-with? address ":")) (edn/read-string address)
    :else address))


(defn- resolve-head-file
  [dir head]
  (let [direct (io/file head)]
    (if (or (.exists direct) (nil? dir))
      direct
      (let [in-dir (io/file dir head)]
        (if (.exists in-dir) in-dir direct)))))


(defn- address-from
  [{:keys [dir head address]}]
  (or (parse-address address)
      (when head
        (let [record (edn/read-string (slurp (resolve-head-file dir head)))]
          (or (:address record) (:manifest record))))))


(defn- covered-manifest?
  [v]
  (and (map? v)
       (map? (:indexes v))
       (contains? (:indexes v) :eavt)))


(defn- datoms-of
  "The generic interpretation: a datom vector, {:datoms [...]}, or (when
  backed by a content store handle) a dao.space.index covered-index manifest;
  anything else is refused, not guessed."
  ([v] (datoms-of v nil nil))
  ([v handle address]
   (cond
     (and (map? v) (vector? (:datoms v))) (:datoms v)
     (and (vector? v) (every? vector? v)) v
     (and handle address (covered-manifest? v)) (dao.index/read-datoms handle address)
     :else (throw (ex-info
                    (str "the snapshot is not a datom value "
                         "(want [e a v t x] rows, {:datoms [...]}, or a dao.space.index manifest; got "
                         (pr-str (if (map? v) (vec (keys v)) (type v))) ")")
                    {})))))


(defn- snapshot-datoms
  "The datoms of the snapshot: through a jing content store (--dir/--log +
   --head or --address) or a plain EDN file (--file)."
  [{:keys [dir file log] :as o}]
  (cond
    file (datoms-of (edn/read-string (slurp file)))

    (or dir log) (let [h (jing-file/create-content-file (or log (str (io/file dir "content.jing"))))
                       a (address-from o)]
                   (try
                     (when-not a
                       (throw (ex-info (str "no address: pass --address or --head\n" (usage)) {})))
                     (let [v (jing/get h a ::absent)]
                       (when (= v ::absent)
                         (throw (ex-info (str "address " a " not present in "
                                              (or log (str dir "/content.jing"))) {})))
                       (datoms-of v h a))
                     (finally (jing/close! h))))

    :else (throw (ex-info (str "no content source: pass --dir, --log or --file\n" (usage)) {}))))


(defn -main
  [& args]
  (let [{:keys [query in] :as o} (opts args)
        _ (require-arg o :query "query")
        datoms (snapshot-datoms o)
        db (query/current (query/relation datoms))
        inputs (concat [db] (when in (edn/read-string in)))
        result (apply query/q (edn/read-string query) inputs)]
    (prn (query/collect result))))
