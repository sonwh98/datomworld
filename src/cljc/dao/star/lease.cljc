(ns dao.star.lease
  "What the dao.lease compositions of dao.star Mode 1 share
   (docs/design/dao.star.md, Liveness): the stream reading helper the halves
   drain with, the one attribution, the medium declarations, and the
   attribution constants naming the sources and the grantors.

   The two halves of the composition live beside this namespace, each
   depending on it, never the reverse: the holder agent a driver threads per
   lease is `dao.star.lease.holder`, and the two grantor-side wrappers (the
   exchange lease, the lineage lease) that author grants and drive the judge
   are `dao.star.lease.grantor`.

   Nothing here reads a clock.  Time is the `:dao.lease/reading` data drained
   from a tick stream the composition feeds, so every lapse is driven by
   appending a tick."
  (:require [dao.stream :as stream]))


(defn- ok?
  [r]
  (= :dao.stream/ok (:dao.stream/outcome r)))


(defn oldest-cursor
  [handle]
  (let [r (stream/cursor handle stream/anchor-oldest)]
    (when-not (ok? r)
      (throw (ex-info "cannot mint a cursor" {:outcome r})))
    (:dao.stream/cursor r)))


(defn drain
  "Read `handle` from `cursor` to `blocked`, never waiting.  Answers
   `{:cursor c :values [v...] :gap? bool :end? bool}`: a `gap` is noted and
   reading continues from its recovery cursor, as the contract has it."
  [handle cursor]
  (loop [c cursor values [] gap? false]
    (let [r (stream/next handle c)]
      (case (:dao.stream/outcome r)
        :dao.stream/ok (recur (:dao.stream/cursor r) (conj values (:dao.stream/value r)) gap?)
        :dao.stream/gap (recur (:dao.stream/cursor r) values true)
        :dao.stream/end {:cursor c :values values :gap? gap? :end? true}
        {:cursor c :values values :gap? gap? :end? false}))))


;; -----------------------------------------------------------------------------
;; The one attribution, and the constants the compositions name
;; -----------------------------------------------------------------------------

(def resolver-bindings #{:per-author-media :envelope-key})

(def exchange-source :egress)
(def lineage-source :session-facts)
(def exchange-lease-source :exchange-lease)
(def lineage-lease-source :lineage-lease)
(def exchange-grantor :boundary-judge)
(def lineage-grantor :lineage-judge)


(defn resolver
  "The one attribution the star compositions share.  Per-author media: the
   source names the author.  Envelope key: the session-facts medium is written
   only by session drivers, each stamping `:dao.star/lineage`, and that stamp
   names the author.  A fact's own claim of authorship is never consulted."
  [source fact]
  (if (= lineage-source source)
    (when-let [s (:dao.star/lineage fact)] {:dao.star/lineage s})
    (case source
      :egress :egress
      :exchange-lease exchange-grantor
      :lineage-lease lineage-grantor
      nil)))


(defn medium-declaration
  [capacity attribution]
  {:retention :evict-oldest :capacity capacity
   :value-domain :portable-values :attribution attribution})


(defn facts-declaration
  "The declaration of the session-facts medium: complete history, no capacity."
  []
  {:retention :complete :value-domain :portable-values})


(defn check-facts-declaration!
  "Assembly check, on the declaration and not the handle: the session-facts
   medium must be declared `:retention :complete`.  Answers the declaration."
  [decl]
  (when-not (and (map? decl) (= :complete (:retention decl)) (not (contains? decl :capacity)))
    (throw (ex-info "the session-facts medium must be declared :retention :complete"
                    {:refused :session-facts :declaration decl})))
  decl)
