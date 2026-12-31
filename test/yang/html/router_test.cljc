(ns yang.html.router-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.lease :as lease]
            [yang.html :as html]
            [yang.html.wire :as wire]
            [yang.html.router :as router]
            [yang.html.router.ingress :as ingress]
            [yang.html.router.request :as request]
            #?@(:cljd []
                :jolt []
                :cljs []
                :clj [[dao.star.facts :as facts]
                      [dao.gui.event.pointer :as gui-pointer]
                      [dao.gui.event.text :as gui-text]])))


;; =============================================================================
;; Test Fixtures & Helpers
;; =============================================================================

(defn- make-post
  ([path query body]
   (make-post path query body {}))
  ([path query body headers]
   {:http/exchange [:test-ex 1]
    :http/event :http/request
    :http/method :post
    :http/path path
    :http/query query
    :http/headers (merge {"content-type" "application/json"} headers)
    :http/body body}))


(defn- make-action-post
  ([occ target-id body]
   (make-action-post occ target-id nil body {}))
  ([occ target-id obs body]
   (make-action-post occ target-id obs body {}))
  ([occ target-id obs body headers]
   (let [url (wire/action-url occ target-id obs)]
     {:http/exchange [:test-ex 1]
      :http/event :http/request
      :http/method :post
      :http/path url
      :http/headers (merge {"content-type" "application/json"} headers)
      :http/body (if (string? body) body (wire/encode-json body))})))


(defn- basic-app-snapshot
  [occ count-val]
  {:dao.star/lineage "lin-main"
   :dao.star/occurrence occ
   :dao.gui/tx 1
   :dao.gui/tree
   [:gui/column {:node-id :root}
    [:gui/text {:node-id :counter-label :value (str "Count: " count-val)}]
    [:gui/button {:node-id :btn/inc :action/id :act/inc :label "Increment"}]
    [:gui/button {:node-id "str-target/alpha" :label "String Target"}]
    [:gui/button {:node-id [:row "item-42" :edit] :label "Vector Target"}]
    [:gui/button {:node-id 42 :label "Integer Target"}]]})


(defn- modal-app-snapshot
  [occ {:keys [modal-open? nested-open? restore-id include-restore-id?]
        :or {include-restore-id? true}}]
  {:dao.star/lineage "lin-modal"
   :dao.star/occurrence occ
   :dao.gui/tree
   [:gui/stack {:node-id :app-root}
    [:gui/column {:node-id :bg-layer}
     [:gui/button {:node-id :btn-open :focus/order -5 :label "Open Modal"}]
     [:gui/button {:node-id :btn-bg-mid :focus/order 0 :label "Middle"}]
     [:gui/button {:node-id :btn-bg-last :focus/order nil :label "Last"}]
     [:gui/button {:node-id :btn-tab-consumer
                   :focus/order 10
                   :focus/consumes-keys #{:tab}
                   :label "Consumes Tab"}]]
    (when modal-open?
      [:gui/overlay (cond-> {:node-id :modal-1
                             :op/precedence 10
                             :focus/trap? true}
                      (and include-restore-id? (some? restore-id))
                      (assoc :focus/restore-id restore-id))
       [:gui/button {:node-id :modal-cancel :focus/order 1 :label "Cancel"}]
       [:gui/button {:node-id :modal-confirm
                     :focus/order 2
                     :focus/default? true
                     :action/id :act/confirm
                     :label "Confirm"}]])
    (when nested-open?
      [:gui/overlay {:node-id :modal-2
                     :op/precedence 20
                     :focus/trap? true
                     :focus/restore-id :modal-confirm}
       [:gui/button {:node-id :nested-ok
                     :focus/order 1
                     :focus/default? true
                     :label "Nested OK"}]])]})


(defn- editor-app-snapshot
  [occ value]
  {:dao.star/lineage "lin-editor"
   :dao.star/occurrence occ
   :dao.gui/state {:state/search {:value value}}
   :dao.gui/tree
   [:gui/column {:node-id :editor-root}
    [:gui/text-input {:node-id :search-input
                      :gui/id :state/search
                      :focus/order 1
                      :placeholder "Type here"}]
    [:gui/text-input {:node-id :other-input
                      :gui/id :state/other
                      :focus/order 2
                      :placeholder "Other"}]
    [:gui/button {:node-id :search-submit
                  :focus/order 3
                  :label "Go"}]]})


(defn- dual-virtual-list-snapshot
  [occ include-b?]
  (let [rows-a [:a0 :a1 :a2 :a3 :a4]
        rows-b [:b0 :b1 :b2 :b3 :b4]]
    {:dao.star/lineage "lin-dual-scroll"
     :dao.star/occurrence occ
     :dao.gui/tree
     [:gui/column {:node-id :dual-root}
      [:gui/list {:node-id :list-a
                  :gui/id :state/list-a
                  :item-count (count rows-a)
                  :item-extent 40
                  :viewport-height 120
                  :row-ids rows-a
                  :render-item (fn [i] [:gui/text {:row/id (nth rows-a i) :value (str "A" i)}])}]
      (when include-b?
        [:gui/list {:node-id :list-b
                    :gui/id :state/list-b
                    :item-count (count rows-b)
                    :item-extent 40
                    :viewport-height 120
                    :row-ids rows-b
                    :render-item (fn [i] [:gui/text {:row/id (nth rows-b i) :value (str "B" i)}])}])]}))


;; =============================================================================
;; 1. Negative Contract, Portability & Total Function Guarantees
;; =============================================================================

(deftest negative-contract-and-portability-test
  (testing "router/request/ingress have zero mutable state, zero GPU/socket requires, exact allowed requires, and portable reader conditionals"
    #?(:cljd nil
       :jolt nil
       :cljs nil
       :clj
       (let [srcs {"router" (slurp "src/cljc/yang/html/router.cljc")
                   "request" (slurp "src/cljc/yang/html/router/request.cljc")
                   "ingress" (slurp "src/cljc/yang/html/router/ingress.cljc")}
             pick-branch (fn [cond-form feature]
                           ;; FIRST matching branch in SOURCE order (Clojure
                           ;; reader semantics) — an earlier :default is never
                           ;; shadowed by a later target feature. Returns the
                           ;; selected 2-element pair; callers use (second e),
                           ;; NOT (val e), because the pair is a vector.
                           (some (fn [[k v]]
                                   (when (or (= k feature) (= k :default))
                                     [k v]))
                                 (partition 2 cond-form)))
             ;; Read each source ONCE with :read-cond :preserve (nothing is
             ;; resolved at read time), then resolve every reader conditional
             ;; EXPLICITLY with ONLY the target feature (+ the standard
             ;; :default branch) active. The JVM reader keeps :clj implicitly
             ;; active even when another :features set is supplied, so
             ;; `:allow` + `:features #{:cljs}` would still select a `:clj`
             ;; branch and hide later :cljs/:cljd/:jolt branches.
             resolve-form
             (letfn [(els
                       [feature form]
                       ;; rebuild FORWARD — (into (empty form) ...) conj-prepends
                       ;; onto lists and would reverse every (ns ...) form
                       (let [elems (mapcat #(resolve-el feature %) form)]
                         (if (vector? form)
                           (vec elems)
                           (apply list elems))))
                     (resolve-el
                       [feature el]
                       (if (reader-conditional? el)
                         (let [bf (. el form)
                               e (pick-branch bf feature)]
                           (cond
                             (nil? e)
                             []

                             (. el splicing)
                             (let [branch (second e)]
                               (if (sequential? branch)
                                 (els feature branch)
                                 (throw (ex-info (str "splicing reader conditional branch is not sequential: "
                                                      (pr-str bf)) {}))))

                             :else
                             (let [r (rf feature (second e))]
                               (if (= ::none r) [] [r]))))
                         (let [r (rf feature el)]
                           (if (= ::none r) [] [r]))))
                     (rf
                       [feature form]
                       (cond
                         (reader-conditional? form)
                         (if-let [e (pick-branch (. form form) feature)]
                           (if (. form splicing)
                             (throw (ex-info (str "splicing reader conditional in value position: "
                                                  (pr-str (. form form))) {}))
                             (rf feature (second e)))
                           ::none)
                         (map? form)
                         (reduce-kv (fn [acc k v]
                                      (let [k (rf feature k)
                                            v (rf feature v)]
                                        (if (or (= ::none k) (= ::none v))
                                          acc
                                          (assoc acc k v))))
                                    {} form)
                         (set? form)
                         (into #{} (keep (fn [el]
                                           (let [r (rf feature el)]
                                             (when-not (= ::none r) r)))
                                         form))
                         (sequential? form) (els feature form)
                         :else form))]
               (fn [feature form] (rf feature form)))
             forms-by-feature
             (into {}
                   (for [[k src] srcs]
                     [k (into {}
                              (for [feature [:cljd :jolt :cljs :clj]]
                                [feature (resolve-form feature
                                                       (binding [*read-eval* false]
                                                         (read-string {:read-cond :preserve}
                                                                      (str "[" src "]"))))]))]))
             ns-syms {"router" 'yang.html.router
                      "request" 'yang.html.router.request
                      "ingress" 'yang.html.router.ingress}
             ;; Expand EVERY :require spec shape to its lib names: bare symbols,
             ;; `[lib :as alias ...]` vectors, and prefix lists in both list and
             ;; vector form (`(prefix s1 s2)` / `[prefix [s2 :as x]]`, keyed by
             ;; whether the element after the lib is a keyword, exactly like
             ;; `require`). Anything unrecognizable is REJECTED — no spec can
             ;; silently evade the allowlist.
             expand-require-libs
             (fn expand
               [specs]
               (loop [s specs acc []]
                 (if-let [spec (first s)]
                   (cond
                     (symbol? spec) (recur (next s) (conj acc spec))
                     (sequential? spec)
                     (let [[lib & more] spec]
                       (if-not (symbol? lib)
                         (throw (ex-info (str "unrecognized :require spec: " (pr-str spec)) {}))
                         (cond
                           (empty? more)
                           ;; [lib] — a one-element vector/list libspec is a
                           ;; plain lib spec, NOT an empty prefix list
                           (recur (next s) (conj acc lib))

                           (keyword? (first more))
                           ;; [lib opts...] — opts (including :refer [f g]
                           ;; values) introduce no additional libs
                           (recur (next s) (conj acc lib))

                           :else
                           ;; prefix list: every suffix is a lib (bare symbol
                           ;; or [suffix opts...]) nested under the prefix
                           (recur (next s)
                                  (into acc
                                        (map (fn [suffix]
                                               (cond
                                                 (symbol? suffix) (symbol (str lib "." suffix))
                                                 (and (sequential? suffix) (symbol? (first suffix)))
                                                 (symbol (str lib "." (first suffix)))
                                                 :else (throw (ex-info (str "unrecognized :require prefix-list suffix: "
                                                                            (pr-str suffix)) {})))))
                                        more)))))
                     :else (throw (ex-info (str "unrecognized :require spec: " (pr-str spec)) {})))
                   acc)))
             ;; Every :require lib name of `k`'s ns form in ONE reader branch,
             ;; with every spec shape expanded and unknown shapes rejected.
             require-syms (fn [k feature]
                            (let [ns-form (first (get-in forms-by-feature [k feature]))]
                              (set (mapcat (fn [clause]
                                             (map str (expand-require-libs (rest clause))))
                                           (filter #(and (seq? %) (= :require (first %))) ns-form)))))
             all-syms (fn [k]
                        (into #{}
                              (comp (filter symbol?) (map str))
                              (mapcat #(tree-seq coll? seq (get-in forms-by-feature [k %]))
                                      [:cljd :jolt :cljs :clj])))
             ;; Exact public export set per READER BRANCH at source level:
             ;; top-level public `defn`s and `def`s (docstring & ^:private
             ;; aware) — a CLJS-only or CLJD-only public defn cannot hide.
             public-var-names
             (letfn [(decl-name
                       [decl-form]
                       (let [args (rest decl-form)
                             args (if (string? (first args)) (rest args) args)
                             nm (first args)]
                         (when (symbol? nm) (str nm))))
                     (private-def?
                       [decl-form]
                       (let [args (rest decl-form)
                             args (if (string? (first args)) (rest args) args)
                             nm (first args)]
                         (and (symbol? nm)
                              (:private (meta nm)))))
                     (top-level-decls
                       [forms]
                       ;; Recursively flatten top-level (do ...) wrappers so a
                       ;; declaration wrapped in `do` inside a reader branch
                       ;; cannot evade the export audit.
                       (mapcat (fn [f]
                                 (if (and (seq? f) (= 'do (first f)))
                                   (top-level-decls (rest f))
                                   [f]))
                               forms))]
               (fn [k feature]
                 (set (keep (fn [f]
                              (when (and (seq? f) (symbol? (first f)))
                                (cond
                                  (= 'defn (first f)) (decl-name f)
                                  (and (= 'def (first f)) (not (private-def? f)))
                                  (decl-name f))))
                            (top-level-decls (get-in forms-by-feature [k feature]))))))
             ;; Exact public export set of each LOADED namespace (JVM truth).
             loaded-publics (fn [k]
                              (set (map str (keys (ns-publics (get ns-syms k))))))
             expected-req {"router" {:cljd #{"clojure.string" "dao.host.text" "dao.lease" "yang.html"
                                             "yang.html.wire"
                                             "yang.html.router.request" "yang.html.router.ingress"}
                                     :jolt #{"clojure.string" "dao.host.text" "dao.lease" "yang.html"
                                             "yang.html.wire"
                                             "yang.html.router.request" "yang.html.router.ingress"}
                                     :cljs #{"clojure.string" "dao.host.text" "dao.lease" "yang.html"
                                             "yang.html.wire"
                                             "yang.html.router.request" "yang.html.router.ingress"}
                                     :clj #{"clojure.string" "dao.host.text" "dao.lease" "yang.html"
                                            "yang.html.wire"
                                            "yang.html.router.request" "yang.html.router.ingress"}}
                           "request" {:cljd #{"clojure.string" "dao.host.bytes" "dao.host.text" "yang.html.wire"
                                              "clojure.edn"}
                                      :jolt #{"clojure.string" "dao.host.bytes" "dao.host.text" "yang.html.wire"
                                              "clojure.edn"}
                                      :cljs #{"clojure.string" "dao.host.bytes" "dao.host.text" "yang.html.wire"
                                              "cljs.reader"}
                                      :clj #{"clojure.string" "dao.host.bytes" "dao.host.text" "yang.html.wire"
                                             "clojure.edn"}}
                           "ingress" {:cljd #{"clojure.string" "yang.html.wire" "yang.html.router.request"}
                                      :jolt #{"clojure.string" "yang.html.wire" "yang.html.router.request"}
                                      :cljs #{"clojure.string" "yang.html.wire" "yang.html.router.request"}
                                      :clj #{"clojure.string" "yang.html.wire" "yang.html.router.request"}}}
             expected-exports
             {"router" #{"decode-signals" "init-session" "render-sse-events" "render-html-document"
                         "observe-tick" "apply-lease-event" "apply-renewal-outcome"
                         "apply-egress-outcome" "reconcile-ingress-gap" "handle-stream-gap"
                         "stage-ui-snapshot" "ack-fact-append" "preview-ui-snapshot"
                         "handle-sse-connect" "handle-terminal-event" "handle-request"
                         "default-adapter-script-url" "default-csp-header" "adapter-script-source"}
              "request" #{"parse-json" "parse-edn-map" "decode-target-id-strict"
                          "decode-signals-strict" "normalize-request" "split-path-and-query"
                          "contains-ascii-control?" "finite-number?" "code-point->str"
                          "default-max-body-bytes"}
              "ingress" #{"root-fact" "consumption-fact" "ended-fact" "export-fact" "fold-fact"
                          "fold-facts" "resolve-token" "classify-path" "route-ingress"
                          "apply-router-forward-outcome" "empty-facts-index"}}]
         ;; every namespace: zero mutable state, zero inline regex flags, :cljd-first conditionals
         (doseq [[k src] srcs]
           (let [syms (all-syms k)]
             (is (not (contains? syms "atom")) (str k ": zero atom"))
             (is (not (contains? syms "volatile!")) (str k ": zero volatile!"))
             (is (not (contains? syms "array-map")) (str k ": zero array-map"))
             (is (not (contains? syms "clojure.core/array-map")) (str k ": zero clojure.core/array-map"))
             ;; Zero Java inline regex flags (?i)/(?s)/(?m) for Dart/JS/Jolt portability
             (is (not (re-find #"#\"[^\"]*\(\?[ismuxd-]+" src)) (str k ": zero inline regex flags"))
             ;; Reader conditionals place :cljd before :jolt/:cljs/:clj
             (doseq [m (re-seq #"#\?\(([^)]+)\)" src)]
               (let [body (second m)]
                 (is (str/starts-with? (str/trim body) ":cljd")
                     (str k ": reader conditional must start with :cljd: " body))))))
         ;; exact allowed requires per namespace PER reader branch
         ;; (:cljd/:jolt/:cljs/:clj), with every spec shape expanded
         (doseq [k ["router" "request" "ingress"]
                 feature [:cljd :jolt :cljs :clj]]
           (is (= (get-in expected-req [k feature]) (require-syms k feature))
               (str k " " feature ": exact allowed requires")))
         ;; exact public export sets (defns AND public def constants such as
         ;; request's `default-max-body-bytes` and ingress's `empty-facts-index`),
         ;; asserted per reader branch at source level AND against each loaded
         ;; namespace
         (doseq [k ["router" "request" "ingress"]
                 feature [:cljd :jolt :cljs :clj]]
           (is (= (get expected-exports k) (public-var-names k feature))
               (str k " " feature ": exact public export set (source forms)")))
         (doseq [k ["router" "request" "ingress"]]
           (is (= (get expected-exports k) (loaded-publics k))
               (str k ": exact public export set (ns-publics)")))
         ;; zero postgraphics/wgpu/stream-http aliases from any of the three namespaces
         (doseq [nsym '[yang.html.router yang.html.router.request yang.html.router.ingress]]
           (let [aliases (set (map (comp str ns-name val) (ns-aliases (the-ns nsym))))]
             (is (not-any? #(or (str/starts-with? % "dao.postgraphics")
                                (str/starts-with? % "yang.postgraphics")
                                (str/starts-with? % "dao.nao")
                                (str/starts-with? % "dao.stream.http"))
                           aliases)
                 (str nsym ": zero postgraphics/wgpu/stream-http aliases")))))))

  (testing "total functions never throw on nil, non-map, or malformed inputs"
    (let [s (router/init-session)]
      (doseq [bad-req [nil
                       "not-a-map"
                       42
                       {}
                       {:http/method :post :http/path nil}
                       {:http/method 123 :http/path "/k/x"}
                       {:http/method :post :http/path "/k/occ" :http/body 12345}]]
        (let [res (router/handle-request s bad-req)]
          (is (map? res))
          (is (empty? (:inputs res)))
          (is (nil? (:input res)))
          (is (= 400 (get-in res [:response :http/status])))))
      (is (= {:ok? false :code :yang.html.router/malformed-json} (request/parse-json nil)))
      (is (= {:ok? false :code :yang.html.router/malformed-edn} (request/parse-edn-map nil)))
      (is (= {} (router/decode-signals nil))))))


;; =============================================================================
;; 2. R3 Fix #1 [BLOCKER]: Terminal Observations Preserve Occurrence Under Default Config
;; =============================================================================

(deftest default-config-focus-to-click-and-full-ime-on-same-occurrence-test
  (testing "default config: focusin -> 200 preserves occurrence -> click -> 200 consumes -> second click -> 409"
    (let [s0 (router/init-session {:lineage "lin-main"})
          s1 (:session (router/preview-ui-snapshot s0 (basic-app-snapshot "occ-1" 0)))
          ;; 1) focusin POST on :btn/inc -> 200, emits focus event, does NOT consume occ-1!
          r-focus (router/handle-request s1 (make-action-post "occ-1" :btn/inc :focus {}))
          s2 (:session r-focus)
          ;; 2) click POST on :btn/inc against SAME occ-1 -> 200, emits tap & consumes occ-1!
          r-click (router/handle-request s2 (assoc (make-action-post "occ-1" :btn/inc {:durationUs 50})
                                                   :http/exchange [:ex :click-1]))
          s3 (:session r-click)
          ;; 3) second click against SAME occ-1 -> 409 stale reprojection + zero inputs!
          r-dup (router/handle-request s3 (assoc (make-action-post "occ-1" :btn/inc {:durationUs 55})
                                                 :http/exchange [:ex :click-2]))]
      (is (= 200 (get-in r-focus [:response :http/status])))
      (is (= :dao.gui.event/focus (get-in r-focus [:input :dao.star/input :event/kind])))
      (is (not (contains? (:consumed-occurrences s2) "occ-1")))

      (is (= 200 (get-in r-click [:response :http/status])))
      (is (= :gesture (get-in r-click [:input :dao.star/input :event/kind])))
      (is (= :btn/inc (get-in r-click [:input :dao.star/input :node-id])))
      (is (contains? (:consumed-occurrences s3) "occ-1"))

      (is (= 409 (get-in r-dup [:response :http/status])))
      (is (= "text/event-stream" (get-in r-dup [:response :http/headers "content-type"])))
      (is (empty? (:inputs r-dup)))
      (is (str/includes? (get-in r-dup [:response :http/body]) "event: datastar-patch-elements\n"))
      (is (= [:http/head :http/chunk :http/end] (mapv :http/effect (:effects r-dup))))))

  (testing "default config: full IME lifecycle (focus -> start -> update -> end -> paired input/change -> click submit) works on SAME occurrence token"
    (let [s0 (router/init-session {:lineage "lin-editor"})
          s1 (:session (router/preview-ui-snapshot s0 (editor-app-snapshot "occ-1" "a😀b")))
          r1 (router/handle-request s1 (make-action-post "occ-1" :search-input :focus {}))
          r2 (router/handle-request (:session r1)
                                    (make-action-post "occ-1" :search-input :ime-start
                                                      {:compositionId "c-1" :editId "e-1"}))
          r3 (router/handle-request (:session r2)
                                    (make-action-post "occ-1" :search-input :ime-preedit
                                                      {:compositionId "c-1" :editId "e-1"
                                                       :data "語" :text "語"
                                                       :selection {:start 1 :length 0}}))
          r4 (router/handle-request (:session r3)
                                    (make-action-post "occ-1" :search-input :ime-end
                                                      {:compositionId "c-1" :editId "e-1"
                                                       :data "語" :text "語" :value "a😀語b"}))
          ;; Follow-up paired input & change carrying full editor value "a😀語b" + shared editId -> deduplicated!
          r5 (router/handle-request (:session r4)
                                    (make-action-post "occ-1" :search-input :text-input
                                                      {:compositionId "c-1" :editId "e-1"
                                                       :text "a😀語b" :value "a😀語b"}))
          r6 (router/handle-request (:session r5)
                                    (make-action-post "occ-1" :search-input :text-commit
                                                      {:compositionId "c-1" :editId "e-1"
                                                       :text "a😀語b" :value "a😀語b"}))
          ;; Finally click Submit button -> 200 & consumes occ-1!
          r7 (router/handle-request (:session r6)
                                    (make-action-post "occ-1" :search-submit {:durationUs 20}))]
      (is (every? #(= 200 (get-in % [:response :http/status])) [r1 r2 r3 r4 r5 r6 r7]))
      (is (= :ime-preedit (get-in r2 [:input :dao.star/input :event/kind])))
      (is (= :ime-preedit (get-in r3 [:input :dao.star/input :event/kind])))
      (is (= :text-commit (get-in r4 [:input :dao.star/input :event/kind])))
      (is (= "語" (get-in r4 [:input :dao.star/input :text])))
      (is (empty? (:inputs r5)))
      (is (empty? (:inputs r6)))
      (is (= :gesture (get-in r7 [:input :dao.star/input :event/kind])))
      (is (contains? (:consumed-occurrences (:session r7)) "occ-1")))))


;; =============================================================================
;; 3. R3 Fix #2 [BLOCKER]: Fenced Pending Fact Acknowledgements (No Overwrite,
;;    Qualified Ack Required, Recheck Lease & Predecessor, Zero Fabricated :ok)
;; =============================================================================

(deftest fenced-fact-acknowledgements-and-mode1-replay-test
  (testing "authoritative staging (stage-ui-snapshot) NEVER fabricates :ok; second stage refuses overwrite; unqualified/mismatched/post-retirement acks are rejected"
    (let [s0 (router/init-session {:lineage "lin-main"})
          ;; 1) No-ack staging via stage-ui-snapshot stages ONLY (never fabricates :ok!);
          ;;    committing requires the exact-:append-id qualified ack via ack-fact-append below
          staged1 (router/stage-ui-snapshot s0 (basic-app-snapshot "lin-main" 0))
          aid1 (:append-id staged1)
          s-staged (:session staged1)
          ;; 2) Attempting to stage a SECOND snapshot while append is pending MUST fail (no overwrite!)
          overwrite-attempt (router/stage-ui-snapshot s-staged (basic-app-snapshot "occ-hijack" 99))
          ;; 3) Unqualified {:dao.stream/outcome :dao.stream/ok} MUST be rejected!
          unqual-ack (router/ack-fact-append s-staged {:dao.stream/outcome :dao.stream/ok})
          ;; 4) Mismatched :append-id MUST be rejected!
          wrong-ack (router/ack-fact-append s-staged {:dao.stream/outcome :dao.stream/ok
                                                      :append-id [999 "lin-main" "occ-hijack"]})
          ;; 5) Failed append (:dao.stream/full) with matching :append-id keeps :unpublished intact
          fail-ack (router/ack-fact-append s-staged {:dao.stream/outcome :dao.stream/full
                                                     :append-id aid1})
          ;; 6) Real matching qualified ack publishes "lin-main"!
          ok-ack (router/ack-fact-append (:session fail-ack)
                                         {:dao.stream/outcome :dao.stream/ok
                                          :append-id aid1})
          s1 (:session ok-ack)
          ;; 7) Stage successor occ-2, then RETIRE the lineage before ack arrives -> ack MUST be rejected!
          staged2 (router/stage-ui-snapshot s1 (basic-app-snapshot "occ-2" 1))
          aid2 (:append-id staged2)
          s-retired (router/apply-lease-event (:session staged2) {:lease/op :retire})
          ack-after-retire (router/ack-fact-append s-retired {:dao.stream/outcome :dao.stream/ok
                                                              :append-id aid2})
          ;; 8) Duplicate/reused occurrence rejected by fact fold before rendering
          ok-occ2 (:session (router/ack-fact-append (:session staged2)
                                                    {:dao.stream/outcome :dao.stream/ok
                                                     :append-id aid2}))
          dup-stage (router/stage-ui-snapshot ok-occ2 (basic-app-snapshot "lin-main" 999))]
      (is (true? (:ok? staged1)))
      (is (false? (:published? staged1)))
      (is (some? aid1))
      (is (nil? (:occurrence-id s-staged)))
      ;; no-ack staging contract: pending facts held for the facts medium,
      ;; zero broadcast/effects until ack-fact-append commits
      (is (pos? (count (:pending-facts staged1))))
      (is (every? map? (:pending-facts staged1)))
      (is (empty? (:effects staged1)))
      (is (= "" (:sse-payload staged1)))
      (is (some? (get-in staged1 [:session :unpublished])))

      (is (false? (:ok? overwrite-attempt)))
      (is (= :yang.html.router/append-already-pending (get-in overwrite-attempt [:diagnostics 0 :code])))
      (is (= aid1 (get-in overwrite-attempt [:session :unpublished :append-id])))

      (is (false? (:published? unqual-ack)))
      (is (= :yang.html.router/unqualified-fact-ack (get-in unqual-ack [:diagnostics 0 :code])))

      (is (false? (:published? wrong-ack)))
      (is (= :yang.html.router/mismatched-fact-ack (get-in wrong-ack [:diagnostics 0 :code])))

      (is (false? (:published? fail-ack)))
      (is (= :yang.html.router/fact-append-failed (get-in fail-ack [:diagnostics 0 :code])))

      (is (true? (:published? ok-ack)))
      (is (= "lin-main" (:occurrence-id s1)))

      (is (false? (:published? ack-after-retire)))
      (is (= :yang.html.router/lineage-ended (get-in ack-after-retire [:diagnostics 0 :code])))
      (is (= "lin-main" (:occurrence-id (:session ack-after-retire))))

      (is (false? (:ok? dup-stage)))
      (is (= :yang.html.router/fact-fold-rejected (get-in dup-stage [:diagnostics 0 :code])))))

  (testing "full typed targets round-trip & consecutive multiline SSE patches over one open subscription"
    (let [s0 (router/init-session {:lineage "lin-main"})
          s1 (:session (router/preview-ui-snapshot s0 (basic-app-snapshot "occ-1" 0)))
          sse-res (router/handle-request s1 {:http/exchange [:ex :sse-1]
                                             :http/method :get
                                             :http/path "/s/occ-1"})
          s2 (:session sse-res)]
      (is (= [:http/head :http/chunk] (mapv :http/effect (:effects sse-res))))
      (doseq [[idx [target expected-action-id]] (map-indexed vector
                                                             [[:btn/inc :act/inc]
                                                              ["str-target/alpha" nil]
                                                              [[:row "item-42" :edit] nil]
                                                              [42 nil]])]
        (let [occ (str "occ-t-" idx)
              st (:session (router/preview-ui-snapshot s2 (basic-app-snapshot occ idx)))
              post-res (router/handle-request st (make-action-post occ target {:durationUs 1200}))
              payload (get-in post-res [:input :dao.star/input])]
          (is (= 200 (get-in post-res [:response :http/status])))
          (is (= target (:node-id payload)))
          #?(:cljd (is (cond
                         (keyword? target) (keyword? (:node-id payload))
                         (string? target) (string? (:node-id payload))
                         (vector? target) (vector? (:node-id payload))
                         (integer? target) (integer? (:node-id payload))
                         :else false))
             :default (is (= (type target) (type (:node-id payload)))))
          (is (= expected-action-id (:action/id payload)))
          (is (= {:count 1 :contacts 1 :duration-us 1200} (:payload payload)))))

      (let [p1 (router/preview-ui-snapshot
                 s2
                 {:dao.star/lineage "lin-main"
                  :dao.star/occurrence "occ-m1"
                  :dao.gui/tree [:gui/column {:node-id :root}
                                 [:gui/text {:node-id :t :value "Line 1\r\nLine 2\nLine 3"}]]})
            p2 (router/preview-ui-snapshot
                 (:session p1)
                 {:dao.star/lineage "lin-main"
                  :dao.star/occurrence "occ-m2"
                  :dao.gui/tree [:gui/column {:node-id :root}
                                 [:gui/text {:node-id :t :value "Patch 2\nSecond line"}]]})]
        (is (= [:http/chunk] (mapv :http/effect (:effects p1))))
        (is (= [:http/chunk] (mapv :http/effect (:effects p2))))
        (doseq [sse [(:sse-payload p1) (:sse-payload p2)]]
          (let [elem-block (first (str/split sse #"\n\n" 2))
                lines (str/split elem-block #"\n")]
            (is (= "event: datastar-patch-elements" (first lines)))
            (is (every? #(str/starts-with? % "data: elements ") (rest lines))))
          (is (str/includes? sse "event: datastar-patch-signals\n"))))))

  (testing "complete-history replay (root, successor, Mode 2 export, lapse) + router forward loss"
    (let [s0 (router/init-session {:lineage "lin-replay"})
          s1 (:session (router/preview-ui-snapshot s0 (assoc (basic-app-snapshot "lin-replay" 0)
                                                             :dao.star/lineage "lin-replay")))
          s2 (:session (router/preview-ui-snapshot s1 (assoc (basic-app-snapshot "occ-2" 1)
                                                             :dao.star/lineage "lin-replay")))
          exp-f (ingress/export-fact "lin-replay" "occ-2"
                                     (keyword "segment" (str "sha256-" (apply str (repeat 64 "a"))))
                                     "cust-1"
                                     {:yin.k/modules {'app nil}})
          l-grant (lease/grant "lease-r1" {:dao.star/lineage "lin-replay"} :yang.html/router {:ms 30000})
          l-lapse (lease/lapsed "lease-r1" :silence)
          all-facts (conj (vec (:facts s2)) exp-f l-grant l-lapse)
          idx-before-lapse (ingress/fold-facts (conj (vec (:facts s2)) exp-f l-grant))
          idx-after-lapse (ingress/fold-facts all-facts)
          routed (ingress/route-ingress
                   {:mount-path "/"}
                   (conj (vec (:facts s2)) exp-f)
                   [l-grant]
                   [{:http/event :http/request :http/exchange [:ex 1] :http/path "/"}
                    {:http/event :http/request :http/exchange [:ex 2] :http/path "/s/lin-replay"}
                    {:http/event :http/request :http/exchange [:ex 3] :http/path "/k/occ-2"}
                    {:http/event :http/request :http/exchange [:ex 4] :http/path "/k/lin-replay"}
                    {:http/event :http/request :http/exchange [:ex 5] :http/path "/k/never-seen"}])
          r-after-fail (ingress/apply-router-forward-outcome
                         (:router routed) [:ex 3] :sess/lin-replay {:dao.stream/outcome :dao.stream/full})
          r-after-ok (ingress/apply-router-forward-outcome
                       r-after-fail [:ex 2] :sess/lin-replay {:dao.stream/outcome :dao.stream/ok})]
      (is (= [:begin :subscribe :input :stale :begin] (mapv :kind (:commands routed))))
      (is (= {:kind :current :lineage "lin-replay"} (ingress/resolve-token idx-before-lapse "occ-2")))
      (is (= {:kind :ended :lineage "lin-replay"} (ingress/resolve-token idx-after-lapse "occ-2")))
      (is (not (contains? (:routes r-after-fail) [:ex 3])))
      (is (= :sess/lin-replay (get-in r-after-ok [:routes [:ex 2]])))
      #?(:cljd nil
         :jolt nil
         :cljs nil
         :clj
         (do
           (is (every? facts/valid-fact? (conj (vec (:facts s2)) exp-f)))
           (is (= idx-before-lapse (reduce facts/index-step facts/empty-index
                                           (conj (vec (:facts s2)) exp-f l-grant))))
           (is (= idx-after-lapse (reduce facts/index-step facts/empty-index all-facts))))))))


;; =============================================================================
;; 4. R3 Fix #3 [MAJOR]: Fail-Closed Lease Custody (GET /, Staged SSE Exchange
;;    Grant, Activity-Gated Lineage Renewal, Gap Reconciliation)
;; =============================================================================

(deftest fail-closed-lease-custody-and-gap-reconciliation-test
  (testing "GET / gated on lineage lease; SSE staged until exchange grant; idle lineage emits ZERO renewals"
    (let [s0 (router/init-session {:lineage "lin-lease"
                                   :lease-config {:self :router-a
                                                  :grantor :grantor-1
                                                  :renewal-interval {:ms 400}
                                                  :heartbeat-interval {:ms 250}}})
          ;; 1) Before lineage grant: GET / AND snapshot projection MUST be refused!
          doc-before (router/handle-request s0 {:http/exchange [:ex :doc0] :http/method :get :http/path "/"})
          snap-before (router/stage-ui-snapshot
                        s0 (assoc (basic-app-snapshot "lin-lease" 0) :dao.star/lineage "lin-lease"))
          ;; Feed tick {:ms 100}; unrelated grant & wrong-holder grant ignored
          s-t0 (:session (router/observe-tick s0 (lease/tick {:ms 100})))
          s-after-foreign (-> s-t0
                              (router/apply-lease-event
                                (lease/grant "lease-other" {:dao.star/lineage "lin-OTHER"} :router-a {:ms 1000})
                                {:source :grantor-1})
                              (router/apply-lease-event
                                (lease/grant "lease-wrong-h" {:dao.star/lineage "lin-lease"} :router-B {:ms 1000})
                                {:source :grantor-1}))
          ;; Grant lineage lease (duration 1000ms, max 2500ms)
          my-grant (lease/grant "lease-mine" {:dao.star/lineage "lin-lease"} :router-a {:ms 1000}
                                {:dao.lease/max {:ms 2500}})
          s-granted (router/apply-lease-event s-after-foreign my-grant {:source :grantor-1})
          ;; Unrelated lapse ignored
          s-alive (router/apply-lease-event s-granted (lease/lapsed "lease-other" :silence))
          ;; Publish root snapshot with qualified ack
          s1 (:session (router/preview-ui-snapshot
                         s-alive (assoc (basic-app-snapshot "lin-lease" 0) :dao.star/lineage "lin-lease")))
          ;; 2) Now GET / succeeds!
          doc-after (router/handle-request s1 {:http/exchange [:ex :doc1] :http/method :get :http/path "/"})
          ;; 3) Idle lineage (no held SSE, no admitted input) at tick 500 -> ZERO lineage renewals!
          t-idle (router/observe-tick s1 (lease/tick {:ms 500}))
          ;; 4) SSE connect when leases are enabled -> STAGED (zero :http/head, zero :http/chunk until exchange grant!)
          sse-staged (router/handle-request s1 {:http/exchange [:ex :sse-1]
                                                :http/method :get
                                                :http/path "/s/lin-lease"})
          ;; Snapshot broadcast while SSE is staged MUST NOT emit :http/chunk to ungranted exchange!
          pub-while-staged (router/preview-ui-snapshot
                             (:session sse-staged)
                             (assoc (basic-app-snapshot "occ-2" 1) :dao.star/lineage "lin-lease"))
          ;; 5) Grant exchange lease for [:ex :sse-1] at tick {:ms 200}, then flush via observe-tick!
          s-ex-granted (router/apply-lease-event
                         (:session pub-while-staged)
                         (lease/grant "ex-lease-1" {:http/exchange [:ex :sse-1]} :router-a {:ms 1000})
                         {:source :grantor-1 :reading {:ms 200}})
          t-flush (router/observe-tick s-ex-granted (lease/tick {:ms 200}))
          s2 (:session t-flush)
          ;; 6) At tick {:ms 600}: held SSE exists -> lineage renewal + exchange renewal + heartbeat emitted!
          t600 (router/observe-tick s2 (lease/tick {:ms 600}))
          ;; Failed renewal does NOT advance; ok renewal DOES
          s-ren-fail (router/apply-renewal-outcome (:session t600) :lineage
                                                   {:dao.stream/outcome :dao.stream/full} {:ms 600})
          s-ren-ok (router/apply-renewal-outcome s-ren-fail :lineage
                                                 {:dao.stream/outcome :dao.stream/ok} {:ms 600})
          ;; Past bound at {:ms 1600} -> GET / and POST /k refused!
          t1600 (router/observe-tick s-ren-ok (lease/tick {:ms 1600}))
          doc-past (router/handle-request (:session t1600) {:http/exchange [:ex :doc2] :http/method :get :http/path "/"})
          act-past (router/handle-request (:session t1600) (make-action-post "occ-2" :btn/inc {}))
          ;; Egress failure drops exchange; two-way ingress gap reconciliation works both directions
          s-egress-fail (router/apply-egress-outcome s2 [:ex :sse-1] {:dao.stream/outcome :dao.stream/closed})
          recon (router/reconcile-ingress-gap
                  s2
                  #{[:ex :sse-1] [:ex :live-unleased]}
                  {[:ex :sse-1] "ex-l-1"
                   [:ex :ghost] "ex-l-ghost"})
          ;; Exact lineage lapse & retirement + ignored late renewal
          s-lapsed (router/apply-lease-event s2 (lease/lapsed "lease-mine" :silence))
          s-retired (router/apply-lease-event s2 {:lease/op :retire})
          s-late (router/apply-lease-event
                   s-retired
                   (lease/grant "lease-late" {:dao.star/lineage "lin-lease"} :router-a {:ms 1000})
                   {:source :grantor-1 :reading {:ms 650}})
          s-gapped (router/handle-stream-gap s2)]
      (is (= 409 (get-in doc-before [:response :http/status])))
      (is (= :yang.html.router/lease-not-granted (get-in doc-before [:diagnostics 0 :code])))
      (is (false? (:ok? snap-before)))
      ;; lease-holding? contract via stage-ui-snapshot: staging is REFUSED while
      ;; the lineage lease is not held (foreign / wrong-holder grants ignored)
      ;; and ADMITTED once the canonical lineage grant is observed
      (let [refused (router/stage-ui-snapshot
                      s-after-foreign
                      (assoc (basic-app-snapshot "lin-lease" 0) :dao.star/lineage "lin-lease"))
            admitted (router/stage-ui-snapshot
                       s-alive
                       (assoc (basic-app-snapshot "occ-admit" 0) :dao.star/lineage "lin-lease"))]
        (is (false? (:ok? refused)))
        (is (= :yang.html.router/lease-not-granted (get-in refused [:diagnostics 0 :code])))
        (is (true? (:ok? admitted)))
        (is (false? (:published? admitted)))
        (is (some? (:append-id admitted)))
        (is (some? (get-in admitted [:session :unpublished]))))
      (is (= 200 (get-in doc-after [:response :http/status])))

      ;; Idle lineage does NOT renew!
      (is (empty? (:renewals t-idle)))

      ;; SSE staged until exchange lease granted
      (is (true? (:staged? sse-staged)))
      (is (empty? (:effects sse-staged)))
      (is (empty? (:effects pub-while-staged)))

      ;; Flush emits [:http/head :http/chunk] once exchange grant observed
      (is (= [:http/head :http/chunk] (mapv :http/effect (:flush-effects t-flush))))

      ;; Held SSE triggers lineage + exchange renewals & SSE keep-alive heartbeat
      (is (= #{"lease-mine" "ex-lease-1"} (set (map :dao.lease/lease (:renewals t600)))))
      (is (= 1 (count (:heartbeats t600))))
      (is (= ":\n\n" (:http/body (first (:heartbeats t600)))))

      (is (nil? (get-in s-ren-fail [:lease :holder :last-renewal-at])))
      (is (= {:ms 600} (get-in s-ren-ok [:lease :holder :last-renewal-at])))

      (is (= 409 (get-in doc-past [:response :http/status])))
      (is (= 409 (get-in act-past [:response :http/status])))
      (is (empty? (:inputs act-past)))

      (is (empty? (:sse-exchanges s-egress-fail)))
      (is (= [[:ex :live-unleased]] (mapv :http/exchange (:grants-to-issue recon))))
      (is (= [(lease/lapsed "ex-l-ghost" :policy)] (:lapses-to-record recon)))

      (is (true? (:ended? s-lapsed)))
      (is (true? (:ended? s-late)))
      (is (= :yang.html.router/late-renewal-ignored (:code (peek (:diagnostics s-late)))))
      (is (empty? (:sse-exchanges s-gapped)))
      (is (true? (get-in s-gapped [:lease :gapped?]))))))


;; =============================================================================
;; 5. R3 Fix #4 [MAJOR]: CSP-Strict Shell & Adapter Reconnection / Focus Clear /
;;    Signal-Ordered Restoration Contract
;; =============================================================================

(deftest csp-strict-shell-and-adapter-contract-test
  (testing "HTML5 shell emits strict CSP (no unsafe-eval), loads served adapter asset, and wires CSRF meta"
    (let [s0 (router/init-session {:lineage "lin-main"
                                   :title "Counter App"
                                   :csrf-token "csrf-tok-99"})
          s1 (:session (router/preview-ui-snapshot s0 (basic-app-snapshot "occ-1" 0)))
          shell-res (router/handle-request s1 {:http/exchange [:ex :doc]
                                               :http/event :http/request
                                               :http/method :get
                                               :http/path "/"})
          resp (:response shell-res)
          csp (get-in resp [:http/headers "content-security-policy"])
          doc (:http/body resp)
          asset-res (router/handle-request s1 {:http/exchange [:ex :js]
                                               :http/event :http/request
                                               :http/method :get
                                               :http/path router/default-adapter-script-url})
          js-body (get-in asset-res [:response :http/body])]
      (is (= 200 (:http/status resp)))
      (is (str/includes? csp "script-src 'self'"))
      (is (not (str/includes? csp "unsafe-eval")))
      (is (str/starts-with? doc "<!DOCTYPE html>"))
      (is (str/includes? doc "<meta name=\"dao-csrf\" content=\"csrf-tok-99\">"))
      (is (str/includes? doc (str "<script type=\"module\" src=\"" router/default-adapter-script-url "\"></script>")))
      (is (str/includes? doc "data-dao-sse=\"/s/occ-1\""))

      ;; Served adapter JS is eval-free and implements backoff reconnect, explicit blur clear,
      ;; signal-ordered restoration, sequential postQueue, editId, and UTF-16->scalar selection
      (is (= 200 (get-in asset-res [:response :http/status])))
      (is (not (str/includes? js-body "new Function")))
      (is (not (str/includes? js-body "Function(")))
      (is (not (str/includes? js-body "eval(")))
      (is (str/includes? js-body "scheduleReconnect"))
      (is (str/includes? js-body "pendingFocusClear"))
      (is (str/includes? js-body "active.blur()"))
      (is (str/includes? js-body "awaitingSignals"))
      (is (str/includes? js-body "postQueue"))
      (is (str/includes? js-body "utf16ToScalarOffset"))
      (is (str/includes? js-body "editId"))
      (is (str/includes? js-body "x-dao-csrf")))))


;; =============================================================================
;; 6. R3 Fix #5 [MAJOR]: Edit-Identity IME Dedup (Astral Emoji Mid-Text) &
;;    Late Update Rejection After Cancellation
;; =============================================================================

(deftest strict-ime-edit-identity-astral-emoji-and-late-cancel-test
  (testing "mid-text composition with astral emoji ('a😀b'), late update after cancel rejected, preedit cap off commits"
    (let [s0 (:session (router/preview-ui-snapshot
                         (router/init-session {:lineage "lin-editor" :max-preedit-chars 4})
                         (editor-app-snapshot "occ-1" "a😀b")))
          ;; Default config (no :consume-occurrence? workaround!)
          s1 (:session (router/handle-request s0 (make-action-post "occ-1" :search-input :focus {})))
          ;; 1) Orphan ime-end without active composition -> rejected
          r-orphan (router/handle-request
                     s1 (make-action-post "occ-1" :search-input :ime-end {:text "orphan"}))
          ;; 2) Start composition c-1, update with astral emoji + scalar selection, then CANCEL via blur
          r-c1-start (router/handle-request
                       s1 (make-action-post "occ-1" :search-input :ime-start
                                            {:compositionId "c-1" :editId "e-1"}))
          r-c1-upd (router/handle-request
                     (:session r-c1-start)
                     (make-action-post "occ-1" :search-input :ime-preedit
                                       {:compositionId "c-1" :editId "e-1"
                                        :data "a😀b" :text "a😀b"
                                        :selection {:start 2 :length 1}}))
          r-c1-cancel (router/handle-request
                        (:session r-c1-upd)
                        (make-action-post "occ-1" :search-input :blur {}))
          ;; Re-focus editor and send a LATE update for cancelled compositionId "c-1" -> MUST be rejected!
          s-refocused (:session (router/handle-request
                                  (:session r-c1-cancel)
                                  (make-action-post "occ-1" :search-input :focus {})))
          r-late-upd (router/handle-request
                       s-refocused
                       (make-action-post "occ-1" :search-input :ime-preedit
                                         {:compositionId "c-1" :editId "e-1"
                                          :data "resurrect" :text "resurrect"}))
          r-late-end (router/handle-request
                       (:session r-late-upd)
                       (make-action-post "occ-1" :search-input :ime-end
                                         {:compositionId "c-1" :editId "e-1"
                                          :data "resurrect" :text "resurrect"}))
          ;; 3) New composition c-2 in middle of "a😀b": preedit clamped to 4 chars, commit uncapped (10 chars)!
          r-c2-start (router/handle-request
                       (:session r-late-end)
                       (make-action-post "occ-1" :search-input :ime-start
                                         {:compositionId "c-2" :editId "e-2"}))
          r-c2-upd (router/handle-request
                     (:session r-c2-start)
                     (make-action-post "occ-1" :search-input :ime-preedit
                                       {:compositionId "c-2" :editId "e-2"
                                        :data "abcdefgh" :text "abcdefgh"
                                        :selection {:start 2 :length 1}}))
          r-c2-end (router/handle-request
                     (:session r-c2-upd)
                     (make-action-post "occ-1" :search-input :ime-end
                                       {:compositionId "c-2" :editId "e-2"
                                        :data "0123456789" :text "0123456789"
                                        :value "a😀0123456789b"}))
          ;; Follow-up `input` & `change` with full editor value "a😀0123456789b" + editId "e-2" deduplicated!
          r-dup-in (router/handle-request
                     (:session r-c2-end)
                     (make-action-post "occ-1" :search-input :text-input
                                       {:compositionId "c-2" :editId "e-2"
                                        :text "a😀0123456789b" :value "a😀0123456789b"}))
          r-dup-ch (router/handle-request
                     (:session r-dup-in)
                     (make-action-post "occ-1" :search-input :text-commit
                                       {:compositionId "c-2" :editId "e-2"
                                        :text "a😀0123456789b" :value "a😀0123456789b"}))]
      (is (empty? (:inputs r-orphan)))
      (is (= :yang.html.router/unmatched-ime-end (get-in r-orphan [:diagnostics 0 :code])))

      ;; Astral emoji scalar selection {:start 2 :length 1} on "a😀b" (3 scalars) accepted!
      (is (= "a😀b" (get-in r-c1-upd [:input :dao.star/input :text])))
      (is (= {:start 2 :length 1} (get-in r-c1-upd [:input :dao.star/input :selection])))

      ;; Blur cancels c-1 with zero commits
      (is (= :cancel (get-in r-c1-cancel [:inputs 0 :dao.star/input :event/phase])))
      (is (not-any? #(= :text-commit (get-in % [:dao.star/input :event/kind])) (:inputs r-c1-cancel)))

      ;; Late update & late end for cancelled c-1 are REJECTED (never resurrect!)
      (is (empty? (:inputs r-late-upd)))
      (is (= :yang.html.router/stale-ime-composition (get-in r-late-upd [:diagnostics 0 :code])))
      (is (nil? (get-in r-late-upd [:session :ephemeral :ime])))
      (is (empty? (:inputs r-late-end)))
      (is (= :yang.html.router/stale-ime-composition (get-in r-late-end [:diagnostics 0 :code])))

      ;; Preedit clamped to 4 scalars; commit is full 10 chars; follow-up input/change deduplicated!
      (is (= "abcd" (get-in r-c2-upd [:input :dao.star/input :text])))
      (is (= "0123456789" (get-in r-c2-end [:input :dao.star/input :text])))
      (is (empty? (:inputs r-dup-in)))
      (is (empty? (:inputs r-dup-ch)))))

  (testing "unrelated blur ignored; snapshot-driven focus loss & unmount emit canonical cancel; peer text parity"
    (let [s0 (:session (router/preview-ui-snapshot
                         (router/init-session {:lineage "lin-editor"})
                         (editor-app-snapshot "occ-1" "")))
          s1 (:session (router/handle-request s0 (make-action-post "occ-1" :search-input :focus {})))
          s2 (:session (router/handle-request s1 (make-action-post "occ-1" :search-input :ime-start {:compositionId "c-9"})))
          s3 (:session (router/handle-request s2 (make-action-post "occ-1" :search-input :ime-preedit
                                                                   {:compositionId "c-9" :text "draft"})))
          r-unrel-blur (router/handle-request s3 (make-action-post "occ-1" :other-input :blur {}))
          snap-move (router/preview-ui-snapshot
                      (:session r-unrel-blur)
                      (assoc (editor-app-snapshot "occ-2" "")
                             :dao.gui/focus {:focus-id :search-submit}))
          snap-unmount (router/preview-ui-snapshot
                         s3
                         {:dao.star/lineage "lin-editor"
                          :dao.star/occurrence "occ-unmount"
                          :dao.gui/tree [:gui/column {:node-id :empty}
                                         [:gui/text {:value "Editor gone"}]]})]
      (is (empty? (:inputs r-unrel-blur)))
      (is (= :search-input (:focus-id (:session r-unrel-blur))))
      (is (= :focus-lost (get-in snap-move [:cancel-inputs 0 :dao.star/input :reason])))
      (is (= :unmount (get-in snap-unmount [:cancel-inputs 0 :dao.star/input :reason])))
      #?(:cljd nil
         :jolt nil
         :cljs nil
         :clj
         (let [peer-st {:active-generation-id 0
                        :focus {:id :search-input :node-id :search-input :generation-id 0}
                        :geometry {:regions [] :node-metas {}}
                        :subscriptions {}
                        :subscription-order []}
               peer-ev (first (:outputs (gui-text/step-text
                                          peer-st
                                          {:runtime/seq 1
                                           :runtime/value {:input/kind :text-commit
                                                           :generation-id 0
                                                           :input-seq 1
                                                           :time-us 0
                                                           :focus-id :search-input
                                                           :text "hello"}})))
               r-res (router/handle-request s1 (make-action-post "occ-1" :search-input :text-input {:text "hello"}))
               router-ev (get-in r-res [:input :dao.star/input])]
           (is (= (select-keys peer-ev [:event/kind :event/phase :focus-id :node-id :text])
                  (select-keys router-ev [:event/kind :event/phase :focus-id :node-id :text]))))))))


;; =============================================================================
;; 7. R3 Fix #6 [MAJOR]: Bounds on Already-Decoded Maps, EDN Char Literals &
;;    Non-String Query + Canonical Target & Overflow-Safe Selection
;; =============================================================================

(deftest strict-decoding-decoded-map-bounds-edn-chars-and-non-string-query-test
  (testing "already-decoded map bodies enforce depth & byte caps; EDN char control literals rejected; non-string query returns 400 cleanly"
    (let [s0 (router/init-session {:lineage "lin-main" :max-body-bytes 128})
          s1 (:session (router/preview-ui-snapshot s0 (basic-app-snapshot "occ-1" 0)))
          s1-big (:session (router/preview-ui-snapshot
                             (router/init-session {:lineage "lin-main"})
                             (basic-app-snapshot "occ-1" 0)))
          act-q (str "action=" (wire/percent-encode (wire/encode-target-id :btn/inc)))
          ;; Deeply nested already-decoded map (depth 70 > 64) under normal byte limit hits depth cap
          deep-map (reduce (fn [acc _] {:a acc}) {:leaf 1} (range 70))
          ;; Oversized already-decoded map (> 128 bytes) hits byte cap
          big-map {:payload (apply str (repeat 200 "x"))}
          ;; EDN char literal control characters (\u0000 and \u0007)
          edn-null-char "{:c \\u0000}"
          edn-bell-char "{:c \\u0007}"
          r-deep (router/handle-request s1-big (make-post "/k/occ-1" act-q deep-map))
          r-big (router/handle-request s1 (make-post "/k/occ-1" act-q big-map))
          r-edn-null (router/handle-request
                       s1 (make-post "/k/occ-1" act-q edn-null-char {"content-type" "application/edn"}))
          r-edn-bell (router/handle-request
                       s1 (make-post "/k/occ-1" act-q edn-bell-char {"content-type" "application/edn"}))]
      (is (= 400 (get-in r-deep [:response :http/status])))
      (is (= :yang.html.router/malformed-body (get-in r-deep [:diagnostics 0 :code])))
      (is (empty? (:inputs r-deep)))

      (is (= 400 (get-in r-big [:response :http/status])))
      (is (= :yang.html.router/payload-too-large (get-in r-big [:diagnostics 0 :code])))
      (is (empty? (:inputs r-big)))

      (is (= 400 (get-in r-edn-null [:response :http/status])))
      (is (= :yang.html.router/control-char-injection (get-in r-edn-null [:diagnostics 0 :code])))
      (is (empty? (:inputs r-edn-null)))

      (is (= 400 (get-in r-edn-bell [:response :http/status])))
      (is (= :yang.html.router/control-char-injection (get-in r-edn-bell [:diagnostics 0 :code])))
      (is (empty? (:inputs r-edn-bell)))

      ;; Non-string :http/query values return 400 cleanly (never throw in str/split!)
      (doseq [bad-q [123 [:bad] {:a 1} :kw]]
        (let [r-get (router/handle-request s1 {:http/method :get :http/path "/s/occ-1" :http/query bad-q})
              r-post (router/handle-request s1 {:http/method :post :http/path "/k/occ-1" :http/query bad-q :http/body "{}"})
              r-dec (request/decode-signals-strict {:http/method :get :http/path "/s/occ-1" :http/query bad-q})]
          (is (= 400 (get-in r-get [:response :http/status])))
          (is (= 400 (get-in r-post [:response :http/status])))
          (is (= {:ok? false :code :yang.html.router/malformed-request} r-dec))))))

  (testing "pre-read EDN nesting cap, single-form EOF, canonical targets & overflow-safe selection"
    (let [deep-edn (str (apply str (repeat 70 "{:a ")) "1" (apply str (repeat 70 "}")))]
      (is (= {:ok? false :code :yang.html.router/malformed-edn} (request/parse-edn-map deep-edn)))
      (doseq [bad ["{:a 1} {:b 2}"
                   "{:a #uuid \"00000000-0000-0000-0000-000000000000\"}"
                   "{:a #_ignored 1}"
                   "#:foo{:a 1}"
                   "{::alias 1}"]]
        (is (false? (:ok? (request/parse-edn-map bad))))))
    (doseq [bad ["e:[:row 42] :trailing" "e:#_discard [:row 42]" "e:[::alias 1]" "n:0042" "n:42 :extra"]]
      (is (nil? (request/decode-target-id-strict bad))))
    (let [s0 (:session (router/preview-ui-snapshot
                         (router/init-session {:lineage "lin-editor"})
                         (editor-app-snapshot "occ-1" "")))
          s1 (:session (router/handle-request s0 (make-action-post "occ-1" :search-input :focus {})))
          r-huge (router/handle-request
                   s1
                   (make-action-post "occ-1" :search-input :ime-preedit
                                     {:text "abc"
                                      :selection {:start 9223372036854775807 :length 1}}))]
      (is (= 400 (get-in r-huge [:response :http/status])))
      (is (= :yang.html.router/malformed-text-selection (get-in r-huge [:diagnostics 0 :code]))))))


;; =============================================================================
;; 8. Target Permissions, Server-Bound Focus, Trap-Checked Wheel & Peer Parity
;; =============================================================================

(deftest permissions-wheel-trap-and-reducer-parity-test
  (testing "text editor click rejected; spoofed body focusId rejected; trap/intercept wheel + peer parity"
    (let [s-ed (:session (router/preview-ui-snapshot
                           (router/init-session {:lineage "lin-editor"})
                           (editor-app-snapshot "occ-1" "")))
          click-on-input (router/handle-request s-ed (make-action-post "occ-1" :search-input {}))
          s-ed-f (:session (router/handle-request s-ed (make-action-post "occ-1" :search-input :focus {})))
          spoof (router/handle-request
                  s-ed-f
                  (make-action-post "occ-1" :other-input :text-input
                                    {:focusId (wire/encode-target-id :search-input) :text "spoofed"}))
          snap-trapped
          {:dao.star/lineage "lin-wheel-trap"
           :dao.star/occurrence "occ-wt1"
           :dao.gui/tree
           [:gui/scroll {:node-id :bg-scroll-y :axis :y :scroll/can-scroll #{:up :down}}
            [:gui/overlay {:node-id :modal-1 :focus/trap? true :op/precedence 10}
             [:gui/scroll {:node-id :modal-scroll-x :axis :x :scroll/can-scroll #{:left :right}}
              [:gui/text {:value "Horizontal modal scroller"}]]]]}
          s-trap (:session (router/preview-ui-snapshot
                             (router/init-session {:lineage "lin-wheel-trap"})
                             snap-trapped))
          w-escape (router/handle-request
                     s-trap (make-action-post "occ-wt1" :modal-scroll-x :wheel
                                              {:delta {:x 0 :y 40} :position {:x 10 :y 10} :timeUs 100}))
          w-zero (router/handle-request
                   s-trap (make-action-post "occ-wt1" :modal-scroll-x :wheel
                                            {:delta {:x 0 :y 0} :position {:x 10 :y 10} :timeUs 101}))
          w-ok (router/handle-request
                 s-trap (make-action-post "occ-wt1" :modal-scroll-x :wheel
                                          {:delta {:x 25 :y 0} :position {:x 10 :y 10}
                                           :deltaUnit "pixel" :phase "discrete" :modifiers ["shift"] :timeUs 102}))]
      (is (= 403 (get-in click-on-input [:response :http/status])))
      (is (= :dao.gui.event/focus-mismatch (get-in spoof [:diagnostics 0 :code])))
      (is (empty? (:inputs spoof)))
      (is (empty? (:inputs w-escape)))
      (is (empty? (:inputs w-zero)))
      (is (= :modal-scroll-x (get-in w-ok [:input :dao.star/input :node-id])))
      #?(:cljd nil
         :jolt nil
         :cljs nil
         :clj
         (let [peer-state {:active-generation-id 0
                           :active-coordinate-space-id :viewport
                           :focus-trap-stack [{:root-id :modal-1}]
                           :geometry {:regions [{:node-id :modal-scroll-x
                                                 :paint-order 10
                                                 :bounds {:x 0 :y 0 :width 200 :height 200}
                                                 :interaction/path [{:node-id :bg-scroll-y}
                                                                    {:node-id :modal-1}
                                                                    {:node-id :modal-scroll-x}]}]
                                      :node-metas {:bg-scroll-y {:scroll/can-scroll #{:up :down}}
                                                   :modal-1 {:focus/trap? true :op/precedence 10}
                                                   :modal-scroll-x {:scroll/can-scroll #{:left :right}}}}
                           :subscriptions {}
                           :subscription-order []}
               peer-ok (gui-pointer/step-wheel
                         peer-state
                         {:runtime/seq 1
                          :runtime/value {:event/kind :wheel :phase :discrete :generation-id 0
                                          :frame-id 0 :coordinate-space-id :viewport :input-seq 1
                                          :time-us 102 :position {:x 10.0 :y 10.0}
                                          :delta {:x 25.0 :y 0.0} :delta/unit :pixel :modifiers #{:shift}}})
               peer-escape (gui-pointer/step-wheel
                             peer-state
                             {:runtime/seq 2
                              :runtime/value {:event/kind :wheel :phase :discrete :generation-id 0
                                              :frame-id 0 :coordinate-space-id :viewport :input-seq 2
                                              :time-us 103 :position {:x 10.0 :y 10.0}
                                              :delta {:x 0.0 :y 40.0} :delta/unit :pixel :modifiers #{}}})]
           (is (= (select-keys (first (:outputs peer-ok))
                               [:event/kind :phase :delta :delta/unit :modifiers :node-id :target-path])
                  (select-keys (get-in w-ok [:input :dao.star/input])
                               [:event/kind :phase :delta :delta/unit :modifiers :node-id :target-path])))
           (is (empty? (:outputs peer-escape))))))))


;; =============================================================================
;; 9. FIFO Release, Unmount Pruning, Per-View Clears, Modal Trap & Security
;; =============================================================================

(deftest fifo-pruning-per-view-clears-modal-and-security-test
  (testing "FIFO release, unmount pruning, per-view nil clears & scroll anchor correction"
    (let [snap3 {:dao.star/lineage "lin-eph"
                 :dao.star/occurrence "occ-e1"
                 :dao.gui/tree
                 [:gui/column {:node-id :root}
                  [:gui/scroll {:node-id :sc-1 :gui/id :g/sc-1 :axis :y} [:gui/text {:value "1"}]]
                  [:gui/scroll {:node-id :sc-2 :gui/id :g/sc-2 :axis :y} [:gui/text {:value "2"}]]
                  [:gui/scroll {:node-id :sc-3 :gui/id :g/sc-3 :axis :y} [:gui/text {:value "3"}]]]}
          s0 (:session (router/preview-ui-snapshot
                         (router/init-session {:lineage "lin-eph" :max-ephemeral-entries 2})
                         snap3))
          ;; Default config: scroll preserves occurrence!
          s1 (:session (router/handle-request s0 (make-action-post "occ-e1" :sc-1 :scroll {:scrollTop 10})))
          s2 (:session (router/handle-request s1 (make-action-post "occ-e1" :sc-2 :scroll {:scrollTop 20})))
          s3 (:session (router/handle-request s2 (make-action-post "occ-e1" :sc-3 :scroll {:scrollTop 30})))
          ord (get-in s3 [:ephemeral :scroll-order])
          s4 (:session (router/preview-ui-snapshot
                         s3
                         {:dao.star/lineage "lin-eph"
                          :dao.star/occurrence "occ-e2"
                          :dao.gui/tree
                          [:gui/column {:node-id :root}
                           [:gui/scroll {:node-id :sc-3 :gui/id :g/sc-3 :axis :y} [:gui/text {:value "3"}]]]}))
          a1 (router/preview-ui-snapshot
               (router/init-session {:lineage "lin-dual-scroll"})
               (dual-virtual-list-snapshot "occ-1" true))
          a2 (router/preview-ui-snapshot (:session a1) (dual-virtual-list-snapshot "occ-2" false))
          a3 (router/preview-ui-snapshot (:session a2) (dual-virtual-list-snapshot "occ-3" false))
          a4 (router/preview-ui-snapshot (:session a3)
                                         {:dao.star/lineage "lin-dual-scroll"
                                          :dao.star/occurrence "occ-4"
                                          :dao.gui/tree [:gui/column {:node-id :done} [:gui/text {:value "Done"}]]})]
      (is (= [:g/sc-2 :g/sc-3] ord))
      #?(:clj (is (not= "clojure.lang.APersistentVector$SubVector" (.getName (class ord)))))
      (is (= #{:g/sc-3} (set (keys (get-in s4 [:ephemeral :scroll])))))
      (is (nil? (get-in a2 [:signals "daoScrollCorrections" "k:state/list-b"])))
      (is (str/includes? (:sse-payload a2) "\"k:state/list-b\":null"))
      (is (not (contains? (get-in a3 [:signals "daoScrollCorrections"]) "k:state/list-b")))
      (is (nil? (get-in a4 [:signals "daoScrollCorrections"])))))

  (testing "lineage-checked SSE, idempotent exchange open, strict Origin/CSRF, modal trap restoration & CRLF/injection"
    (let [s0 (router/init-session {:lineage "lin-A"})
          s1 (:session (router/preview-ui-snapshot s0 (assoc (basic-app-snapshot "occ-a1" 0)
                                                             :dao.star/lineage "lin-A")))
          s1-shared (update s1 :facts-index
                            #(reduce ingress/fold-fact % [(ingress/root-fact "lin-B")
                                                          (ingress/consumption-fact "lin-B" "occ-b1" "lin-B")]))
          foreign-sse (router/handle-request s1-shared {:http/exchange [:ex :foreign]
                                                        :http/method :get
                                                        :http/path "/s/occ-b1"})
          open1 (router/handle-request s1-shared {:http/exchange [:ex :same-ex]
                                                  :http/method :get
                                                  :http/path "/s/occ-a1"})
          open2 (router/handle-request (:session open1) {:http/exchange [:ex :same-ex]
                                                         :http/method :get
                                                         :http/path "/s/occ-a1"})
          s-sec (:session (router/preview-ui-snapshot
                            (router/init-session {:lineage "lin-sec"
                                                  :origin "https://app.example"
                                                  :csrf-token "secret-csrf-1"})
                            (assoc (basic-app-snapshot "occ-1" 0) :dao.star/lineage "lin-sec")))
          absent-origin (router/handle-request
                          s-sec (make-action-post "occ-1" :btn/inc nil {}
                                                  {"content-type" "application/json"
                                                   "x-dao-csrf" "secret-csrf-1"}))
          missing-csrf (router/handle-request
                         s-sec (make-action-post "occ-1" :btn/inc nil {}
                                                 {"content-type" "application/json"
                                                  "origin" "https://app.example"}))
          s-m0 (:session (router/preview-ui-snapshot
                           (router/init-session {:lineage "lin-modal"})
                           (modal-app-snapshot "occ-1" {:modal-open? false})))
          s-m1 (:session (router/handle-request s-m0 (make-action-post "occ-1" :btn-open :focus {})))
          m-open (router/preview-ui-snapshot s-m1 (modal-app-snapshot "occ-2" {:modal-open? true :restore-id :btn-open}))
          bg-click (router/handle-request (:session m-open) (make-action-post "occ-2" :btn-bg-mid {}))
          m-close (router/preview-ui-snapshot (:session m-open) (modal-app-snapshot "occ-3" {:modal-open? false}))]
      (is (true? (:stale-subscribe? foreign-sse)))
      (is (= [:http/head :http/chunk] (mapv :http/effect (:effects open1))))
      (is (true? (:idempotent-reopen? open2)))
      (is (= [:http/chunk] (mapv :http/effect (:effects open2))))
      (is (= 403 (get-in absent-origin [:response :http/status])))
      (is (= 403 (get-in missing-csrf [:response :http/status])))
      (is (= 403 (get-in bg-click [:response :http/status])))
      (is (= :btn-open (:focus-id (:session m-close))))
      (is (nil? (get-in m-close [:signals "daoActiveTrap"])))
      (is (str/includes? (:sse-payload m-close) "\"daoActiveTrap\":null")))))


;; =============================================================================
;; 10. R4 Surgical Regression Suite (All 5 R3 Review Items)
;; =============================================================================

(deftest r4-surgical-regressions-test
  (testing "R4 #1 [BLOCKER]: ack opts cannot override frozen occurrence/lineage; exact :append-id required; current lease tick checked at ack"
    (let [s0 (router/init-session {:lineage "lin-main"
                                   :lease-config {:self :router-a
                                                  :grantor :grantor-1
                                                  :renewal-interval {:ms 400}}})
          s-t0 (:session (router/observe-tick s0 (lease/tick {:ms 100})))
          s-g (router/apply-lease-event
                s-t0
                (lease/grant "lease-r4" {:dao.star/lineage "lin-main"} :router-a {:ms 1000})
                {:source :grantor-1})
          ;; Stage root "lin-main" with explicit staging reading {:ms 200}
          staged (router/stage-ui-snapshot
                   s-g (basic-app-snapshot "lin-main" 0) {:reading {:ms 200}})
          aid (:append-id staged)
          s-staged (:session staged)
          ;; 1) Ack without :append-id (even with lineage+occurrence) MUST be rejected!
          no-aid (router/ack-fact-append s-staged {:dao.stream/outcome :dao.stream/ok
                                                   :dao.star/lineage "lin-main"
                                                   :dao.star/occurrence "lin-main"})
          ;; 2) Ack with conflicting {:occurrence "different"} MUST NOT override rendered occurrence!
          override-attempt (router/ack-fact-append
                             s-staged
                             {:dao.stream/outcome :dao.stream/ok :append-id aid}
                             {:occurrence "different"})
          ;; 3) Lease expires between stage (100ms) and ack (tick advances to 1200ms past 1000ms duration)!
          ;;    Even though stage was called with {:reading {:ms 200}}, ack MUST check CURRENT tick 1200ms!
          s-expired (:session (router/observe-tick s-staged (lease/tick {:ms 1200})))
          ack-expired (router/ack-fact-append
                        s-expired
                        {:dao.stream/outcome :dao.stream/ok :append-id aid}
                        {:reading {:ms 200}})
          ;; 4) Clean ack while lease is still live renders strictly "lin-main" matching :facts-index
          clean-ack (router/ack-fact-append
                      s-staged {:dao.stream/outcome :dao.stream/ok :append-id aid})]
      (is (false? (:published? no-aid)))
      (is (= :yang.html.router/unqualified-fact-ack (get-in no-aid [:diagnostics 0 :code])))

      (is (false? (:published? override-attempt)))
      (is (= :yang.html.router/mismatched-fact-ack (get-in override-attempt [:diagnostics 0 :code])))

      (is (false? (:published? ack-expired)))
      (is (= :yang.html.router/lease-not-granted (get-in ack-expired [:diagnostics 0 :code])))

      (is (true? (:published? clean-ack)))
      (is (= "lin-main" (:occurrence-id (:session clean-ack))))
      (is (= "lin-main" (get-in (:session clean-ack) [:facts-index :current "lin-main"])))))

  (testing "R4 #2 [MAJOR]: grant-first then SSE subscribe joins immediately; pending grant cleared on lapse or close"
    (let [s0 (router/init-session {:lineage "lin-join"
                                   :lease-config {:self :router-a
                                                  :grantor :grantor-1
                                                  :renewal-interval {:ms 400}}})
          s-t0 (:session (router/observe-tick s0 (lease/tick {:ms 100})))
          s-lin (router/apply-lease-event
                  s-t0
                  (lease/grant "lin-l1" {:dao.star/lineage "lin-join"} :router-a {:ms 1000})
                  {:source :grantor-1})
          s1 (:session (router/preview-ui-snapshot
                         s-lin (assoc (basic-app-snapshot "lin-join" 0) :dao.star/lineage "lin-join")))
          ;; Deliver exchange grant BEFORE handle-sse-connect!
          s-pre-grant (router/apply-lease-event
                        s1
                        (lease/grant "ex-pre-1" {:http/exchange [:ex :grant-first]} :router-a {:ms 1000})
                        {:source :grantor-1 :reading {:ms 150}})
          ;; Subscribe request arrives AFTER grant -> immediately opens (NOT staged)!
          sub-res (router/handle-request s-pre-grant {:http/exchange [:ex :grant-first]
                                                      :http/method :get
                                                      :http/path "/s/lin-join"})
          ;; Pending grant cleared cleanly on lapse OR terminal :http/closed
          s-pre2 (router/apply-lease-event
                   s1
                   (lease/grant "ex-pre-2" {:http/exchange [:ex :will-lapse]} :router-a {:ms 1000})
                   {:source :grantor-1 :reading {:ms 150}})
          s-after-lapse (router/apply-lease-event s-pre2 (lease/lapsed "ex-pre-2" :silence))
          s-pre3 (router/apply-lease-event
                   s1
                   (lease/grant "ex-pre-3" {:http/exchange [:ex :will-close]} :router-a {:ms 1000})
                   {:source :grantor-1 :reading {:ms 150}})
          s-after-close (:session (router/handle-terminal-event
                                    s-pre3 {:http/event :http/closed :http/exchange [:ex :will-close]}))]
      (is (contains? (:pending-exchange-grants s-pre-grant) [:ex :grant-first]))
      (is (false? (:staged? sub-res)))
      (is (= [:http/head :http/chunk] (mapv :http/effect (:effects sub-res))))
      (is (not (contains? (:pending-exchange-grants (:session sub-res)) [:ex :grant-first])))
      (is (not (contains? (:pending-exchange-grants s-after-lapse) [:ex :will-lapse])))
      (is (not (contains? (:pending-exchange-grants s-after-close) [:ex :will-close])))))

  (testing "R4 #3 + R5 [MAJOR]: monotonic daoProjectionRevision across shell, SSE patches, and 409 reprojections + adapter revision guard"
    (let [s0 (router/init-session {:lineage "lin-rev"})
          p1 (router/preview-ui-snapshot s0 (assoc (basic-app-snapshot "occ-1" 0) :dao.star/lineage "lin-rev"))
          s1 (:session p1)
          shell1 (router/handle-request s1 {:http/exchange [:ex :doc] :http/method :get :http/path "/"})
          ;; Consume occ-1 and capture 409 stale reprojection at rev 1
          s1-used (:session (router/handle-request s1 (make-action-post "occ-1" :btn/inc {})))
          stale-rev1 (router/handle-request s1-used (make-action-post "occ-1" :btn/inc {}))
          ;; Publish occ-2 -> rev 2 > rev 1
          p2 (router/preview-ui-snapshot s1-used (assoc (basic-app-snapshot "occ-2" 1) :dao.star/lineage "lin-rev"))
          ;; adapter-script is internal now: exercise the served GET adapter route
          asset-res (router/handle-request
                      s1-used
                      {:http/exchange [:ex :adapter]
                       :http/event :http/request
                       :http/method :get
                       :http/path router/default-adapter-script-url})
          js (get-in asset-res [:response :http/body])]
      (is (= 1 (:projection-revision s1)))
      (is (= 1 (get-in p1 [:signals "daoProjectionRevision"])))
      (is (str/includes? (get-in shell1 [:response :http/body]) "daoProjectionRevision"))
      (is (str/includes? (:sse-payload p1) "\"daoProjectionRevision\":1"))
      (is (str/includes? (get-in stale-rev1 [:response :http/body]) "\"daoProjectionRevision\":1"))
      (is (= 2 (:projection-revision (:session p2))))
      (is (= 2 (get-in p2 [:signals "daoProjectionRevision"])))
      (is (str/includes? (:sse-payload p2) "\"daoProjectionRevision\":2"))
      (is (= 200 (get-in asset-res [:response :http/status])))
      (is (str/includes? js "createStreamPairer"))
      (is (str/includes? js "consumeSseResponse"))
      (is (str/includes? js "pendingElements"))
      (is (str/includes? js "lastAppliedRevision"))
      (is (str/includes? js "daoProjectionRevision"))
      (is (str/includes? js "droppedStalePairs"))
      (is (str/includes? js "droppedIncompletePairs"))))

  (testing "R4 #4 [MAJOR]: IME commit -> paired input (deduped) -> ordinary typing 'x' (commits!) -> blur"
    (let [s0 (:session (router/preview-ui-snapshot
                         (router/init-session {:lineage "lin-editor"})
                         (editor-app-snapshot "occ-1" "a😀b")))
          s1 (:session (router/handle-request s0 (make-action-post "occ-1" :search-input :focus {})))
          s2 (:session (router/handle-request s1 (make-action-post "occ-1" :search-input :ime-start
                                                                   {:compositionId "c-1" :editId "e-1"})))
          r-end (router/handle-request s2 (make-action-post "occ-1" :search-input :ime-end
                                                            {:compositionId "c-1" :editId "e-1"
                                                             :data "語" :text "語" :value "a😀語b"}))
          ;; 1) Single paired input with post-composition value "a😀語b" -> deduplicated!
          r-paired (router/handle-request (:session r-end)
                                          (make-action-post "occ-1" :search-input :text-input
                                                            {:compositionId "c-1" :editId "e-1"
                                                             :text "a😀語b" :value "a😀語b"}))
          ;; 2) Subsequent ordinary typing "x" -> MUST emit a fresh :text-commit (even if stale editId sent!)
          r-type-x (router/handle-request (:session r-paired)
                                          (make-action-post "occ-1" :search-input :text-input
                                                            {:compositionId "c-1" :editId "e-1"
                                                             :text "a😀語bx" :value "a😀語bx"}))
          ;; 3) Blur in the same editor -> emits :dao.gui.event/blur cleanly
          r-blur (router/handle-request (:session r-type-x)
                                        (make-action-post "occ-1" :search-input :blur {}))]
      (is (= "語" (get-in r-end [:input :dao.star/input :text])))
      (is (empty? (:inputs r-paired)))
      (is (= 1 (count (:inputs r-type-x))))
      (is (= :text-commit (get-in r-type-x [:input :dao.star/input :event/kind])))
      (is (= "a😀語bx" (get-in r-type-x [:input :dao.star/input :text])))
      (is (= :dao.gui.event/blur (get-in r-blur [:input :dao.star/input :event/kind])))))

  (testing "R4 #5 [MAJOR]: lazy seq (repeat 1) & huge concrete vector fail immediately; non-string explicit :query not masked by inline URI query"
    (let [s0 (router/init-session {:lineage "lin-main" :max-body-bytes 128})
          s1 (:session (router/preview-ui-snapshot s0 (basic-app-snapshot "occ-1" 0)))
          act-q (str "action=" (wire/percent-encode (wire/encode-target-id :btn/inc)))
          ;; Infinite lazy seq MUST be rejected immediately without realizing!
          r-lazy (router/handle-request s1 (make-post "/k/occ-1" act-q {:items (repeat 1)}))
          ;; Huge concrete vector MUST fail immediately against node budget!
          r-huge-vec (router/handle-request s1 (make-post "/k/occ-1" act-q {:items (vec (range 100000))}))
          ;; Non-string explicit :http/query / :query alongside inline URI query MUST NOT be masked!
          r-masked-post (router/handle-request
                          s1 {:http/method :post
                              :http/path (str "/k/occ-1?" act-q)
                              :http/query 123
                              :http/body "{}"})
          r-masked-dec (request/decode-signals-strict
                         {:http/method :post
                          :http/path (str "/k/occ-1?" act-q)
                          :query [:bad]
                          :http/body "{}"})]
      (is (= 400 (get-in r-lazy [:response :http/status])))
      (is (= :yang.html.router/malformed-body (get-in r-lazy [:diagnostics 0 :code])))
      (is (empty? (:inputs r-lazy)))

      (is (= 400 (get-in r-huge-vec [:response :http/status])))
      (is (= :yang.html.router/payload-too-large (get-in r-huge-vec [:diagnostics 0 :code])))
      (is (empty? (:inputs r-huge-vec)))

      (is (= 400 (get-in r-masked-post [:response :http/status])))
      (is (= :yang.html.router/malformed-request (get-in r-masked-post [:diagnostics 0 :code])))
      (is (= {:ok? false :code :yang.html.router/malformed-request} r-masked-dec)))))
