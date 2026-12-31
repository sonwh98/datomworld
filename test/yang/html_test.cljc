(ns yang.html-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [yang.html :as html]
            [yang.html.wire :as wire]
            [yang.html.viewport :as vp]))


;; =============================================================================
;; 1. Negative Contract, Dart/Portable Regex Safety & Total Function Guarantees
;; =============================================================================

(deftest negative-contract-and-portable-regex-test
  (testing "yang.html + numeric/wire/viewport leaves: zero GPU/HTTP requires, exact allowed requires per reader branch, exact public exports, zero array-map, zero Java inline regex flags"
    #?(:clj
       (let [srcs {"yang.html" "src/cljc/yang/html.cljc"
                   "yang.html.numeric" "src/cljc/yang/html/numeric.cljc"
                   "yang.html.wire" "src/cljc/yang/html/wire.cljc"
                   "yang.html.viewport" "src/cljc/yang/html/viewport.cljc"}
             preserved-forms
             (into {}
                   (map (fn [[nspath path]]
                          [nspath (binding [*read-eval* false]
                                    (read-string {:read-cond :preserve}
                                                 (str "[" (slurp path) "]")))]))
                   srcs)
             ;; Resolve preserved reader conditionals EXPLICITLY with ONLY the
             ;; target feature (+ the standard :default branch) active. The JVM
             ;; reader keeps :clj implicitly active even when another :features
             ;; set is supplied, so `:allow` + `:features #{:cljs}` would still
             ;; select a `:clj` branch and hide later :cljs/:cljd/:jolt
             ;; branches — resolve the :preserve forms ourselves instead.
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
             forms-by-ns
             (into {}
                   (map (fn [[nspath _]]
                          [nspath (into {}
                                        (map (fn [feature]
                                               [feature (resolve-form feature
                                                                      (get preserved-forms nspath))]))
                                        [:cljd :jolt :cljs :clj])]))
                   srcs)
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
             ;; Every :require lib name from EVERY :require clause in EVERY
             ;; reader branch (:cljd/:jolt/:cljs/:clj), with every spec shape
             ;; expanded and unknown shapes rejected.
             require-syms (fn [nspath feature]
                            (let [ns-form (first (get-in forms-by-ns [nspath feature]))]
                              (set (mapcat (fn [clause]
                                             (map str (expand-require-libs (rest clause))))
                                           (filter #(and (seq? %) (= :require (first %))) ns-form)))))
             per-branch-req
             {"yang.html"        {:cljd #{"clojure.string" "yang.html.numeric" "yang.html.wire" "yang.html.viewport"}
                                  :jolt #{"clojure.string" "yang.html.numeric" "yang.html.wire" "yang.html.viewport"}
                                  :cljs #{"clojure.string" "yang.html.numeric" "yang.html.wire" "yang.html.viewport"}
                                  :clj #{"clojure.string" "yang.html.numeric" "yang.html.wire" "yang.html.viewport"}}
              "yang.html.numeric" {:cljd #{} :jolt #{} :cljs #{} :clj #{}}
              "yang.html.wire"   {:cljd #{"clojure.string" "dao.host.text" "yang.html.numeric" "clojure.edn"}
                                  :jolt #{"clojure.string" "dao.host.text" "yang.html.numeric" "clojure.edn"}
                                  :cljs #{"clojure.string" "dao.host.text" "yang.html.numeric" "cljs.reader"}
                                  :clj #{"clojure.string" "dao.host.text" "yang.html.numeric" "clojure.edn"}}
              "yang.html.viewport" {:cljd #{"yang.html.numeric"} :jolt #{"yang.html.numeric"}
                                    :cljs #{"yang.html.numeric"} :clj #{"yang.html.numeric"}}}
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
               (fn [nspath feature]
                 (set (keep (fn [f]
                              (when (and (seq? f) (symbol? (first f)))
                                (cond
                                  (= 'defn (first f)) (decl-name f)
                                  (and (= 'def (first f)) (not (private-def? f)))
                                  (decl-name f))))
                            (top-level-decls (get-in forms-by-ns [nspath feature]))))))
             ;; Exact public export set of each LOADED namespace (JVM truth).
             loaded-publics (fn [nspath]
                              (set (map str (keys (ns-publics (symbol nspath))))))
             expected-exports
             {"yang.html" #{"render" "scoped-focus-order" "tab-step" "restore-focus-target"}
              "yang.html.numeric" #{"finite-number?" "layout-number?" "safe-int?" "format-number"
                                    "safe-int-min" "safe-int-max" "max-layout-number"}
              "yang.html.wire" #{"valid-target-id?" "encode-target-id" "decode-target-id"
                                 "encode-dom-key" "decode-dom-key" "escape-html"
                                 "percent-encode" "percent-decode" "action-url"
                                 "decode-action-url" "sanitize-url" "encode-json"
                                 "format-sse-signals" "format-sse-patch" "sse-head-effect"}
              "yang.html.viewport" #{"build-extent-index" "admit-extent-index" "update-extent-index"
                                     "extent-index-get" "extent-index-offset" "extent-index-find"
                                     "extent-index-window" "admit-extent-index-warm"
                                     "compute-virtual-window*"}}]
         ;; every namespace: exact per-branch requires AND per-branch exports,
         ;; exact JVM exports, zero array-map, zero inline regex flags, zero
         ;; GPU/HTTP aliases
         (doseq [[nspath path] srcs]
           (let [src (slurp path)
                 all-syms (into #{}
                                (comp (filter symbol?) (map str))
                                (mapcat #(tree-seq coll? seq (get-in forms-by-ns [nspath %]))
                                        [:cljd :jolt :cljs :clj]))]
             (doseq [feature [:cljd :jolt :cljs :clj]]
               (is (= (get-in per-branch-req [nspath feature]) (require-syms nspath feature))
                   (str nspath " " feature ": exact allowed requires"))
               (is (= (get expected-exports nspath) (public-var-names nspath feature))
                   (str nspath " " feature ": exact public export set (source forms)")))
             (is (= (get expected-exports nspath) (loaded-publics nspath))
                 (str nspath ": exact public export set (ns-publics)"))
             (is (not (contains? all-syms "array-map")) (str nspath ": zero array-map"))
             (is (not (contains? all-syms "clojure.core/array-map")) (str nspath ": zero clojure.core/array-map"))
             ;; Finding #1: Zero Java inline flags (?i)/(?s)/(?m) in regex literals (Dart RegExp compat)
             (is (not (re-find #"#\"[^\"]*\(\?[ismuxd-]+" src)) (str nspath ": zero inline regex flags"))
             (let [aliases (set (map (comp str ns-name val) (ns-aliases (the-ns (symbol nspath)))))]
               (is (not-any? #(or (str/starts-with? % "dao.postgraphics")
                                  (str/starts-with? % "yang.postgraphics")
                                  (str/starts-with? % "dao.nao")
                                  (str/starts-with? % "dao.stream.http"))
                             aliases)
                   (str nspath ": zero postgraphics/wgpu/stream-http aliases"))))))))

  (testing "Finding #1: CSS validation rejects mixed-case injections using flag-free regex (through render)"
    (doseq [bad ["URL(https://evil.com/a.png)"
                 "Expression(alert(1))"
                 "JavaScript:alert(1)"
                 "red; @IMPORT url(evil.css)"
                 "BEHAVIOR: url(x.htc)"
                 "-MOZ-BINDING: url(x.xml)"]]
      (let [res (html/render [:gui/text {:node-id :css-probe
                                         :value "probe"
                                         :style {:background-color bad}}]
                             {:occurrence "occ-0"})
            diag (some #(and (= :yang.html/invalid-style-value (:code %))
                             (= :background-color (:property %))
                             (= bad (:value %)))
                       (:diagnostics res))]
        (is (some? diag) (str "should reject " bad))
        (is (not (str/includes? (:html res) bad))
            (str "rejected declaration must be absent from emitted HTML: " bad)))))

  (testing "Finding #11: Total-render contract never throws on malformed axis, surface, or extreme numbers"
    (doseq [input [nil
                   []
                   "plain text"
                   {:not-a-tree true}
                   [:gui/future-widget {:node-id :fut} [:gui/text {:value "inside"}]]
                   ;; Malformed scroll axis (non-keyword, unknown keyword, nil)
                   [:gui/scroll {:node-id :bad-scroll-1 :axis 123} [:gui/text {:value "x"}]]
                   [:gui/scroll {:node-id :bad-scroll-2 :axis :diagonal} [:gui/text {:value "x"}]]
                   [:gui/scroll {:node-id :bad-scroll-3 :axis nil} [:gui/text {:value "x"}]]
                   ;; Missing / malformed surface contributor & callback refusal
                   [:gui/surface {:node-id :bad-surf :surface/mode :html-fn :surface/kind :missing/k}]
                   [:gui/surface {:node-id :bad-svg :surface/kind :html/svg :svg/shapes [:not-a-map]}]
                   ;; Extreme finite numbers (1e30, -1e30) & non-finite (NaN, Inf)
                   [:gui/column {:node-id :extreme-dims
                                 :width 1.0e30
                                 :height -1.0e30
                                 :min-width ##NaN
                                 :max-width ##Inf
                                 :padding [1.0e30 0 0 0]
                                 :aspect-ratio 1.0e30}
                    [:gui/text {:value "safe"}]]
                   ;; Virtualized list with extreme viewport-offset / item-extent
                   [:gui/list {:node-id :extreme-list
                               :item-count 10
                               :item-extent 1.0e30
                               :viewport-offset 1.0e30
                               :viewport-height 1.0e30
                               :render-item (fn [i] [:gui/text {:row/id (str "r" i) :value "x"}])}]]]
      (let [res (html/render input {:occurrence "occ-0"})]
        (is (map? res))
        (is (string? (:html res)))
        (is (string? (:css res)))
        (is (map? (:signals res)))
        (is (vector? (:focus-order res)))
        (is (map? (:focus-model res)))
        (is (vector? (:diagnostics res)))))
    ;; Verify diagnostics were emitted for malformed axis & extreme dimensions
    (let [scroll-res (html/render [:gui/scroll {:node-id :bad-scroll :axis 123}])]
      (is (some #(= :yang.html/invalid-style-value (:code %)) (:diagnostics scroll-res)))
      (is (str/includes? (:html scroll-res) "data-dao-scroll-axis=\"y\"")))
    (let [extreme-res (html/render [:gui/column {:node-id :ext :width 1.0e30 :height ##NaN :min-width ##Inf}])]
      (is (>= (count (filter #(= :yang.html/invalid-style-value (:code %)) (:diagnostics extreme-res))) 3))
      (is (not (str/includes? (:html extreme-res) "1.0E30")))
      (is (not (str/includes? (:html extreme-res) "NaN")))
      (is (not (str/includes? (:html extreme-res) "Infinity"))))
    ;; R3 Item #8 + R4 Item #6: Scalar elevation :offset, malformed extent indices
    ;; (nonnumeric :count, :tree {} with :count 5, :positions with nonnumeric :total),
    ;; and scalar :interaction-states never throw and emit diagnostics
    (let [malformed-tree [:gui/column {:node-id :malformed-root
                                       :gui/style {:elevation {:offset 12 :color "#000" :blur-radius 4}}}
                          [:gui/list {:node-id :bad-idx-list
                                      :item-count 3
                                      :item-extent 20
                                      :extent-index {:count "not-a-number" :total 60}
                                      :viewport-height 60
                                      :row/identity :index
                                      :render-item (fn [i] [:gui/text {:value (str "R" i)}])}]
                          [:gui/list {:node-id :empty-tree-idx
                                      :item-count 5
                                      :item-extent 20
                                      :extent-index {:kind :yang.html/extent-index :count 5 :total 100 :tree {}}
                                      :viewport-height 60
                                      :row/identity :index
                                      :render-item (fn [i] [:gui/text {:value (str "E" i)}])}]
                          [:gui/list {:node-id :bad-total-pos-idx
                                      :item-count 2
                                      :item-extent 20
                                      :extent-index {:positions [0 20 40] :count 2 :total "bad"}
                                      :viewport-height 40
                                      :row/identity :index
                                      :render-item (fn [i] [:gui/text {:value (str "P" i)}])}]]
          res (html/render malformed-tree {:interaction-states {:malformed-root :hover}})
          diag-codes (set (map :code (:diagnostics res)))
          idx-diags (filter #(= :yang.html/invalid-extent-index (:code %)) (:diagnostics res))]
      (is (contains? diag-codes :yang.html/invalid-style-value))
      (is (= 3 (count idx-diags)))
      (is (contains? diag-codes :yang.html/invalid-interaction-states))
      (is (str/includes? (:html res) "R0"))
      (is (str/includes? (:html res) "E0"))
      (is (str/includes? (:html res) "P0")))))


(deftest stage2-snapshot-input-test
  (testing "render accepts a Stage 2 :dao.star/ui snapshot directly"
    (let [snap {:dao.gui/snapshot-version 1
                :dao.star/lineage "lin-1"
                :dao.star/occurrence "occ-42"
                :dao.gui/tx 5
                :dao.gui/tree [:gui/column {:node-id :root}
                               [:gui/toggle {:node-id :t1 :gui/id :dark :label "Dark"}]]
                :dao.gui/state {:dark {:checked? true}}
                :dao.gui/focus {:focus-id :t1 :scope :main}}
          res (html/render snap)]
      (is (empty? (:diagnostics res)))
      (is (str/includes? (:html res) "aria-checked=\"true\""))
      (is (str/includes? (:html res) "data-dao-focused=\"true\""))
      (is (str/includes? (:html res) "data-dao-focus-target=\"k:t1\""))
      (is (= "k:t1" (get (:signals res) "daoFocusId")))
      (let [url (second (re-find #"data-dao-action=\"([^\"]+)\"" (:html res)))]
        (is (= {:occurrence "occ-42" :node-id :t1 :obs nil}
               (wire/decode-action-url url)))))))


;; =============================================================================
;; 2. Collision-Free Reversible Identities & Missing :node-id Enforcement (Finding #3)
;; =============================================================================

(deftest collision-free-identities-and-node-id-requirement-test
  (testing "Finding #3: Reversible, type-preserving DOM keys and action URLs never collide"
    (let [ids ["row/1" "row_2F1" :a "a" ":a" :ns/a "ns/a" 'a 42 [:row 1]]]
      ;; All DOM keys are distinct and round-trip to exact typed identity
      (let [dom-keys (mapv wire/encode-dom-key ids)]
        (is (= (count ids) (count (set dom-keys))))
        (is (= ids (mapv wire/decode-dom-key dom-keys))))
      ;; All action URLs are distinct and decode back to exact typed identity
      (let [urls (mapv #(wire/action-url "occ/1?a=2" %) ids)]
        (is (= (count ids) (count (set urls))))
        (is (= ids (mapv #(:node-id (wire/decode-action-url %)) urls)))
        (is (every? #(= "occ/1?a=2" (:occurrence (wire/decode-action-url %))) urls)))))

  (testing "Finding #3: Interactive controls require explicit :node-id and never substitute :gui/id or reuse tag IDs"
    (let [tree [:gui/column {:node-id :root}
                [:gui/toggle {:gui/id :dark-only :label "Missing node-id"}]
                [:gui/button {:on-tap true :label "No ID button"}]
                [:gui/text-input {:gui/id :email-only}]
                [:gui/viewport-3d {:summary "VP A"}]
                [:gui/viewport-3d {:summary "VP B"}]]
          res (html/render tree {:occurrence "occ-1"})
          h (:html res)
          missing-diags (filter #(= :yang.html/missing-node-id (:code %)) (:diagnostics res))]
      ;; Every control/slot missing :node-id emits :yang.html/missing-node-id
      (is (= 5 (count missing-diags)))
      ;; No dispatch bindings emitted for controls missing :node-id
      (is (not (str/includes? h "data-dao-action=")))
      (is (not (str/includes? h "data-on:click=")))
      (is (not (str/includes? h "data-on:input=")))
      ;; Anonymous GPU slots receive distinct path-based slot IDs (no collision!)
      (let [slot-ids (map second (re-seq #"id=\"(dao-slot-[^\"]+)\"" h))]
        (is (= 2 (count slot-ids)))
        (is (= 2 (count (set slot-ids))))))))


;; =============================================================================
;; 3. Full §3.1 Lowering Table, Stack Intrinsic Sizing, Reserved CSS & Native Pseudo-Classes
;; =============================================================================

(deftest layout-primitives-stack-reserved-css-and-pseudo-classes-test
  (testing "row, column, wrap, grid, CSS-grid stack, overlay (:op/precedence), BoxConstraints, reserved CSS & pseudo-classes"
    (let [theme {:palette {:primary "#2563eb" :hover-bg "#1d4ed8" :active-bg "#1e40af" :ink [0.1 0.1 0.1 1]}
                 :radii {:md 6}
                 :spacing {:sm [4 8 4 8]}}
          tree
          [:gui/column {:node-id :app
                        :gap 12
                        :main-align :space-between
                        :cross-align :stretch
                        :min-width 320
                        :max-width :unbounded
                        :min-height 200
                        :max-height 900
                        :padding [8 16 8 16]}
           [:gui/row {:node-id :toolbar
                      :gap 8
                      :main-align :center
                      :cross-align :baseline
                      :width :fit-content
                      :height :min-content}
            [:gui/text {:node-id :title :a11y/role :heading :a11y/level 1 :value "Dashboard"}]
            [:gui/text {:node-id :badge :flex {:grow 1 :shrink 0 :basis 120} :value "Live"}]]
           [:gui/wrap {:node-id :tags :gap 6}
            [:gui/text {:value "A"}]
            [:gui/text {:value "B"}]]
           [:gui/grid {:node-id :grid
                       :columns [[:px 120] [:fr 1] :auto [:minmax [:px 80] [:fr 2]]]
                       :rows [:auto [:fr 1]]
                       :gap 10}
            [:gui/text {:value "C1"}]
            [:gui/text {:value "C2"}]]
           ;; Finding #9: :gui/stack uses CSS Grid single-cell overlay (no position:absolute!)
           [:gui/stack {:node-id :hero :aspect-ratio [16 9]}
            [:gui/image {:node-id :banner
                         :src "https://example.com/banner.png"
                         :alt "Hero banner"
                         :width 640
                         :height 360
                         :object-fit :cover
                         :aspect-ratio 1.777}]
            [:gui/text {:node-id :watermark :alignment :bottom-right :z-index 5 :value "v3"}]]
           ;; Finding #9: Authored z-index CANNOT override overlay :op/precedence
           [:gui/overlay {:node-id :ov-low
                          :op/precedence 2
                          :z-index 999999
                          :style {:z-index 888888}}
            [:gui/text {:value "Low overlay"}]]
           [:gui/overlay {:node-id :ov-high :op/precedence 15 :backdrop? true}
            [:gui/text {:value "High overlay"}]]
           ;; Finding #9: Authored visibility CANNOT override :visible? false
           [:gui/text {:node-id :hidden-txt
                       :visible? false
                       :style {:visibility "visible"}
                       :value "Secret"}]
           ;; Finding #9: Native CSS pseudo-class rules emitted from shared style cascade
           [:gui/button {:node-id :styled-btn
                         :on-tap true
                         :label "Hover me"
                         :gui/style {:fill :primary
                                     :radius :md
                                     :padding :sm
                                     :hover {:fill :hover-bg}
                                     :pressed {:fill :active-bg}
                                     :focused {:stroke :primary}}}]]
          res (html/render tree {:occurrence "occ-1" :gui/theme theme})
          h (:html res)
          css (:css res)]
      ;; BoxConstraints
      (is (str/includes? h "min-width: 320px"))
      (is (not (str/includes? h "max-width:")))
      (is (str/includes? h "max-height: 900px"))
      (is (str/includes? h "padding: 8px 16px 8px 16px"))
      ;; Grid tracks
      (is (str/includes? h "grid-template-columns: 120px 1fr auto minmax(80px, 2fr)"))
      (is (str/includes? h "grid-template-rows: auto 1fr"))
      ;; Finding #9: Stack uses CSS Grid single-cell (preserves intrinsic sizing, zero position:absolute on children)
      (let [stack-open (re-find #"<div [^>]*class=\"dg-stack\"[^>]*>" h)
            watermark-open (re-find #"<span [^>]*data-dao-node=\"k:watermark\"[^>]*>" h)]
        (is (str/includes? stack-open "display: grid"))
        (is (str/includes? watermark-open "grid-area: 1 / 1"))
        (is (str/includes? watermark-open "align-self: end"))
        (is (str/includes? watermark-open "justify-self: end"))
        (is (str/includes? watermark-open "z-index: 5"))
        (is (not (str/includes? watermark-open "position: absolute"))))
      ;; Finding #9: Reserved overlay z-index and visibility cannot be overridden
      (let [ov-low (re-find #"<div [^>]*data-dao-node=\"k:ov-low\"[^>]*>" h)
            hidden-el (re-find #"<span [^>]*data-dao-node=\"k:hidden-txt\"[^>]*>" h)]
        (is (str/includes? ov-low "z-index: 1002"))
        (is (not (str/includes? ov-low "999999")))
        (is (not (str/includes? ov-low "888888")))
        (is (str/includes? hidden-el "visibility: hidden"))
        (is (not (str/includes? hidden-el "visibility: visible"))))
      (is (some #(= :yang.html/reserved-style-override (:code %)) (:diagnostics res)))
      ;; Finding #9 + R3 Item #6: Base fill for pseudo-controlled property moves to
      ;; scoped stylesheet base rule (NOT inline style="") so native :hover wins!
      (let [btn-dom-id (str "dao-node-" (wire/encode-dom-key :styled-btn))
            btn-el (re-find #"<button [^>]*data-dao-node=\"k:styled-btn\"[^>]*>" h)]
        (is (str/includes? css (str "#" btn-dom-id " { background-color: #2563eb; }")))
        (is (str/includes? css (str "#" btn-dom-id ":hover { background-color: #1d4ed8; }")))
        (is (str/includes? css (str "#" btn-dom-id ":active { background-color: #1e40af; }")))
        (is (str/includes? css (str "#" btn-dom-id ":focus-visible {")))
        (is (< (str/index-of css (str "#" btn-dom-id " { "))
               (str/index-of css (str "#" btn-dom-id ":hover { "))))
        ;; Inline style does NOT contain background-color (would override :hover),
        ;; while non-pseudo properties like border-radius and padding remain inline!
        (is (not (str/includes? btn-el "background-color:")))
        (is (str/includes? btn-el "border-radius: 6px"))
        (is (str/includes? btn-el "padding: 4px 8px 4px 8px"))
        (is (str/includes? h "<style data-dao-styles=\"true\">")))))

  (testing "R4 Item #4: Root :gui/text-area with :hover style never injects <style> inside <textarea>...</textarea>"
    (let [res (html/render
                [:gui/text-area {:node-id :root-notes
                                 :gui/id :notes/body
                                 :value "Initial body text"
                                 :gui/style {:fill "#ffffff"
                                             :hover {:fill "#f1f5f9"}}}]
                {:occurrence "occ-ta"})
          h (:html res)
          ta-inner (second (re-find #"<textarea [^>]*>(.*?)</textarea>" h))]
      (is (empty? (:diagnostics res)))
      ;; Exact initial text inside <textarea>, ZERO <style> pollution!
      (is (= "Initial body text" ta-inner))
      (is (not (str/includes? ta-inner "<style")))
      ;; <style> is emitted cleanly outside <textarea> inside neutral style host wrapper
      (is (str/starts-with? h "<div data-dao-style-host=\"true\"><style data-dao-styles=\"true\">"))
      (is (str/includes? (:css res) ":hover { background-color: #f1f5f9; }")))))


(deftest native-triggers-and-typed-observations-test
  (testing "Finding #8: Tappable row/rect lower to native <button>, text links to <a href>, editors & scroll emit distinct typed observations"
    (let [tree [:gui/column {:node-id :root}
                ;; Leaf tappable row -> native <button>
                [:gui/row {:node-id :card-row :on-tap true}
                 [:gui/text {:value "Tap card"}]]
                ;; Leaf tappable rect -> native <button>
                [:gui/rect {:node-id :tap-rect :on-tap true}
                 [:gui/text {:value "Tap rect"}]]
                ;; Container with nested button -> <div role="button" tabindex="0" data-on:keydown=...>
                [:gui/row {:node-id :outer-card :on-tap true}
                 [:gui/text {:value "Outer"}]
                 [:gui/button {:node-id :inner-btn :on-tap true :label "Inner"}]]
                ;; Text link -> <a href="..."> (and disallowed href stripped!)
                [:gui/text {:node-id :good-txt-link :a11y/role :link :href "/about" :value "About"}]
                [:gui/text {:node-id :bad-txt-link :a11y/role :link :href "javascript:alert(1)" :value "Bad"}]
                ;; Editor with distinct typed observation bindings + value signal binding
                [:gui/text-input {:node-id :email-node
                                  :gui/id :field/email
                                  :input-type :email
                                  :autocomplete "email"}]
                [:gui/text-area {:node-id :bio-node
                                 :gui/id :field/bio
                                 :rows 3}]
                ;; Scroll with typed scroll and wheel observations
                [:gui/scroll {:node-id :main-scroll
                              :gui/id :scroll/main
                              :axis :y
                              :scroll/can-scroll #{:up :down}}
                 [:gui/text {:value "Scrollable"}]]]
          res (html/render tree {:occurrence "occ-8"
                                 :gui/state {:field/email {:value "a@b.com" :preedit {:text "にほん"}}
                                             :field/bio {:value "Hello"}
                                             :scroll/main {:scroll-offset [0 64]}}})
          h (:html res)]
      ;; Native <button> for leaf tappable row and rect
      (is (re-find #"<button [^>]*class=\"dg-row\"[^>]*data-dao-node=\"k:card-row\"" h))
      (is (re-find #"<button [^>]*class=\"dg-rect\"[^>]*data-dao-node=\"k:tap-rect\"" h))
      ;; Outer tappable row with nested button avoids invalid nested <button> and adds keyboard handler
      (let [outer (re-find #"<div [^>]*data-dao-node=\"k:outer-card\"[^>]*>" h)]
        (is (some? outer))
        (is (str/includes? outer "role=\"button\""))
        (is (str/includes? outer "tabindex=\"0\""))
        (is (str/includes? outer "data-on:keydown=")))
      ;; Text link lowers to <a> with sanitized href
      (is (re-find #"<a [^>]*data-dao-node=\"k:good-txt-link\"[^>]*href=\"/about\"" h))
      (let [bad-a (re-find #"<a [^>]*data-dao-node=\"k:bad-txt-link\"[^>]*>" h)]
        (is (some? bad-a))
        (is (not (str/includes? bad-a "href="))))
      (is (some #(= :yang.html/disallowed-url-scheme (:code %)) (:diagnostics res)))
      ;; Editor distinct typed observation bindings (focus, blur, input, change, IME start/preedit/end)
      (let [inp (re-find #"<input [^>]*data-dao-node=\"k:email-node\"[^>]*>" h)
            read-attr (fn [el attr]
                        (some-> (second (re-find (re-pattern (str attr "=\"([^\"]+)\"")) el))
                                (str/replace "&amp;" "&")))
            obs-urls (mapv #(read-attr inp %)
                           ["data-dao-obs-focus" "data-dao-obs-blur"
                            "data-dao-obs-input" "data-dao-obs-change"
                            "data-dao-obs-comp-start" "data-dao-obs-comp-update"
                            "data-dao-obs-comp-end"])]
        (is (= ["focus" "blur" "text-input" "text-commit" "ime-start" "ime-preedit" "ime-end"]
               (mapv #(:obs (wire/decode-action-url %)) obs-urls)))
        (is (every? #(= :email-node (:node-id (wire/decode-action-url %))) obs-urls))
        (is (str/includes? inp "data-on:focus=\"@post(el.dataset.daoObsFocus)\""))
        (is (str/includes? inp "data-on:compositionstart=\"@post(el.dataset.daoObsCompStart)\""))
        (is (str/includes? inp "data-on:compositionupdate=\"@post(el.dataset.daoObsCompUpdate)\""))
        (is (str/includes? inp "data-on:compositionend=\"@post(el.dataset.daoObsCompEnd)\""))
        ;; R3 Item #5: Case-preserving data-bind="<signal-key>" matches exact key in :signals & data-dao-value-signal
        (let [bind-key (read-attr inp "data-bind")
              val-sig-key (read-attr inp "data-dao-value-signal")]
          (is (some? bind-key))
          (is (= bind-key val-sig-key))
          (is (= "a@b.com" (get (:signals res) bind-key)))
          (is (not (str/includes? inp "data-bind:")))))
      ;; Scroll distinct typed scroll and wheel observations
      (let [sc (re-find #"<div [^>]*data-dao-node=\"k:main-scroll\"[^>]*>" h)
            read-attr (fn [el attr]
                        (some-> (second (re-find (re-pattern (str attr "=\"([^\"]+)\"")) el))
                                (str/replace "&amp;" "&")))
            scroll-url (read-attr sc "data-dao-obs-scroll")
            wheel-url  (read-attr sc "data-dao-obs-wheel")]
        (is (= {:occurrence "occ-8" :node-id :main-scroll :obs "scroll"}
               (wire/decode-action-url scroll-url)))
        (is (= {:occurrence "occ-8" :node-id :main-scroll :obs "wheel"}
               (wire/decode-action-url wheel-url)))
        (is (str/includes? sc "data-on:scroll=\"@post(el.dataset.daoObsScroll)\""))
        (is (str/includes? sc "data-on:wheel=\"@post(el.dataset.daoObsWheel)\""))))))


(deftest separated-gui-id-and-node-id-test
  (testing "Two distinct :node-id targets sharing one :gui/id render and dispatch without collision"
    (let [tree [:gui/row {:node-id :bar}
                [:gui/toggle {:node-id :toggle-header :gui/id :pref/dark-mode :label "Header Dark"}]
                [:gui/toggle {:node-id :toggle-footer :gui/id :pref/dark-mode :label "Footer Dark"}]
                [:gui/toggle {:node-id :toggle-cb :gui/id :pref/dark-mode :variant :checkbox :label "Checkbox Dark"}]]
          res (html/render tree {:occurrence "occ-3"
                                 :gui/state {:pref/dark-mode {:checked? true}}})
          h (:html res)]
      (is (empty? (:diagnostics res)))
      (is (= 3 (count (re-seq #"data-dao-gui-id=\"k:pref/dark-mode\"" h))))
      (is (= 2 (count (re-seq #"aria-checked=\"true\"" h))))
      (let [actions (mapv #(wire/decode-action-url (second %))
                          (re-seq #"data-dao-action=\"([^\"]+)\"" h))]
        (is (= [:toggle-header :toggle-footer :toggle-cb]
               (mapv :node-id actions))))
      (is (= [:toggle-cb :toggle-footer :toggle-header]
             (mapv :node-id (:focus-order res)))))))


;; =============================================================================
;; 4. Virtualized Extent Index, Row Keys, Child Context & Reorder/Sort (Findings #6 & #7)
;; =============================================================================

(deftest virtualized-extent-index-and-anchor-preservation-test
  (testing "Finding #7: Precomputed immutable extent index avoids O(N) rebuild, bounds viewport, sizes unmeasured rows, and emits clamped scroll-anchor correction signals"
    (let [est-calls (atom 0)
          est-fn (fn [i]
                   (swap! est-calls inc)
                   (if (even? i) 30 50))
          ;; Cold build once: 1000 rows (40000 total)
          idx0 (vp/build-extent-index 1000 est-fn)
          _ (is (= 1000 @est-calls))
          _ (reset! est-calls 0)
          ;; Single immutable update on row 9 (50 -> 70, +20 delta) without rebuilding
          idx1 (vp/update-extent-index idx0 9 70)
          _ (is (= 40020.0 (:total idx1)))
          evaluated (atom [])
          ;; Render using precomputed extent-index (est-fn is NEVER called!)
          ;; Row 9 measures 70px (matching idx1); row 8 measures 45px (+15px delta above first-visible=10!)
          render-item (fn [i]
                        (swap! evaluated conj i)
                        [:gui/table-row (cond-> {:row/id (str "item-" i)
                                                 :on-tap true}
                                          (= i 8) (assoc :height 45))
                         [:gui/text {:value (str "Row " i)}]])
          ;; Offset 420 = exact start of row 10 in idx1 (5*30 + 4*50 + 70 = 420).
          ;; Viewport height 160 -> rows 10..13 (420..580). Overscan 2 -> [8..15].
          tree [:gui/table {:node-id :big-table
                            :gui/id :state/big-table
                            :columns [{:id :name :label "Name"}]
                            :item-count 1000
                            :item-extent est-fn
                            :extent-index idx1
                            :viewport-offset 420
                            :viewport-height 160
                            :overscan 2
                            :render-item render-item}]
          res (html/render tree {:occurrence "occ-v"})
          h (:html res)
          corr (get-in (:signals res) ["daoScrollCorrections" "k:state/big-table"])]
      (is (empty? (:diagnostics res)))
      ;; ZERO calls to est-fn during warm render with precomputed extent index!
      (is (= 0 @est-calls))
      ;; Strictly evaluated ONLY [8..15]
      (is (= [8 9 10 11 12 13 14 15] @evaluated))
      ;; Viewport container has explicit height/max-height bounding + overflow-y: auto
      (let [tbl-open (re-find #"<table [^>]*data-dao-node=\"k:big-table\"[^>]*>" h)]
        (is (str/includes? tbl-open "overflow-y: auto"))
        (is (str/includes? tbl-open "height: 160px"))
        (is (str/includes? tbl-open "max-height: 160px")))
      ;; Unmeasured row 10 gets its estimated height (30px) in DOM style
      (let [tr-10 (re-find #"<tr [^>]*data-dao-row-id=\"s:item-10\"[^>]*>" h)]
        (is (str/includes? tr-10 "height: 30px")))
      ;; Numeric scroll-anchor correction assertions in :signals (420 + 15 = 435; total 40020 + 15 = 40035)
      (is (= 435.0 (:offset corr)))
      (is (= 40035.0 (:totalExtent corr)))
      (is (= 160.0 (:viewportHeight corr)))
      (is (= "s:item-10" (:anchorRow corr)))
      (is (= 0.0 (:intraOffset corr)))
      ;; Clamping check when offset would exceed total - viewportHeight
      (let [near-end (html/render (assoc-in tree [1 :viewport-offset] 999999)
                                  {:occurrence "occ-v"})
            end-corr (get-in (:signals near-end) ["daoScrollCorrections" "k:state/big-table"])]
        (is (= (- 40020.0 160.0) (:offset end-corr))))
      ;; R3 Item #4: Pre-window clamping — 100px list (5x20px), 40px viewport, offset 100 -> clamps to 60 and renders visible rows [3, 4]!
      (let [clamped-rendered (atom [])
            short-list [:gui/list {:node-id :short-list
                                   :gui/id :state/short-list
                                   :item-count 5
                                   :item-extent 20
                                   :viewport-offset 100
                                   :viewport-height 40
                                   :overscan 0
                                   :row/identity :index
                                   :render-item (fn [i]
                                                  (swap! clamped-rendered conj i)
                                                  [:gui/text {:value (str "Short-" i)}])}]
            short-res (html/render short-list {:occurrence "occ-clamp"})
            short-corr (get-in (:signals short-res) ["daoScrollCorrections" "k:state/short-list"])]
        (is (= [3 4] @clamped-rendered))
        (is (= 60.0 (:offset short-corr)))
        (is (str/includes? (:html short-res) "Short-3"))
        (is (str/includes? (:html short-res) "Short-4")))
      ;; R3 Item #4 + R4 Item #3: Balanced persistent extent tree seek-once window enumeration & :extents-only index normalization
      (let [big-idx (vp/build-extent-index 5000 (fn [i] (+ 20 (mod i 17))))
            win (vp/extent-index-window big-idx 3450 3460)]
        (is (map? (:tree big-idx)))
        (is (= (reduce + 0.0 (map #(+ 20 (mod % 17)) (range 3456)))
               (vp/extent-index-offset big-idx 3456)))
        (is (= 3456 (vp/extent-index-find big-idx (vp/extent-index-offset big-idx 3456))))
        (is (= (mapv #(double (+ 20 (mod % 17))) (range 3450 3460))
               (:extents win)))
        (is (= (vp/extent-index-offset big-idx 3450) (:start-offset win)))
        (is (= (vp/extent-index-offset big-idx 3460) (:end-offset win))))
      ;; R4 Item #3: :extents-only index (5x20px, 40px viewport, offset 100) clamps to 60 and renders rows [3, 4] (NOT row 0!)
      (let [ext-rendered (atom [])
            ext-list [:gui/list {:node-id :extents-only-list
                                 :gui/id :state/extents-only
                                 :item-count 5
                                 :extent-index {:extents [20 20 20 20 20]}
                                 :viewport-offset 100
                                 :viewport-height 40
                                 :overscan 0
                                 :row/identity :index
                                 :render-item (fn [i]
                                                (swap! ext-rendered conj i)
                                                [:gui/text {:value (str "ExtRow-" i)}])}]
            ext-res (html/render ext-list {:occurrence "occ-ext"})
            ext-corr (get-in (:signals ext-res) ["daoScrollCorrections" "k:state/extents-only"])]
        (is (empty? (:diagnostics ext-res)))
        (is (= [3 4] @ext-rendered))
        (is (= 60.0 (:offset ext-corr)))
        (is (not (str/includes? (:html ext-res) "ExtRow-0")))
        (is (str/includes? (:html ext-res) "ExtRow-3"))
        (is (str/includes? (:html ext-res) "ExtRow-4")))
      ;; R5 Item #1 + R10: Pure EDN extent index + warm render on 5,000-row index visits strictly
      ;; O(log N + V + overscan) nodes (zero O(N) tree scans, zero per-row root descents, zero tokens).
      (let [pure-edn? (fn pure-edn?
                        [x]
                        (cond
                          (or (nil? x) (boolean? x) (number? x) (string? x) (keyword? x) (symbol? x)) true
                          (map? x) (every? (fn [[k v]] (and (pure-edn? k) (pure-edn? v))) x)
                          (vector? x) (every? pure-edn? x)
                          :else false))
            big-idx (-> (vp/build-extent-index 5000 (fn [i] (+ 20 (mod i 17))))
                        (vp/update-extent-index 2500 88))
            tree [:gui/list {:node-id :warm-5k
                             :gui/id :state/warm-5k
                             :item-count 5000
                             :extent-index big-idx
                             :viewport-offset 50000
                             :viewport-height 160
                             :overscan 2
                             :row/identity :index
                             :render-item (fn [i] [:gui/text {:value (str "W-" i)}])}]]
        (is (= #{:kind :chunk-size :count :total :tree} (set (keys big-idx))))
        (is (pure-edn? big-idx))
        #?(:clj
           (let [node-checks (atom 0)
                 root-gets (atom 0)
                 orig-shallow @#'vp/valid-extent-node-shallow?
                 orig-get @#'vp/tree-get-extent]
             (with-redefs [vp/valid-extent-node-shallow? (fn [n]
                                                           (swap! node-checks inc)
                                                           (orig-shallow n))
                           vp/tree-get-extent (fn [n i]
                                                (swap! root-gets inc)
                                                (orig-get n i))]
               (let [warm-res (html/render tree {:occurrence "occ-warm"})]
                 (is (empty? (:diagnostics warm-res)))
                 ;; 5,000 rows => 79 leaves / 157 tree nodes; O(log N + V + overscan) visits far fewer than 80
                 (is (pos? @node-checks))
                 (is (< @node-checks 80))
                 (is (= 0 @root-gets)))))))
      ;; R5 Item #2: Tampered/inconsistent extent totals rejected at admission with diagnostic + clamped fallback!
      (let [tampered-idx (assoc (vp/build-extent-index [20 20 20 20 20]) :total 200)
            rendered-idx (atom [])
            t-list [:gui/list {:node-id :tampered-list
                               :gui/id :state/tampered-list
                               :item-count 5
                               :item-extent 20
                               :extent-index tampered-idx
                               :viewport-offset 100
                               :viewport-height 40
                               :overscan 0
                               :row/identity :index
                               :render-item (fn [i]
                                              (swap! rendered-idx conj i)
                                              [:gui/text {:value (str "T-" i)}])}]
            t-res (html/render t-list {:occurrence "occ-tamp"})
            t-corr (get-in (:signals t-res) ["daoScrollCorrections" "k:state/tampered-list"])]
        (is (some #(= :yang.html/invalid-extent-index (:code %)) (:diagnostics t-res)))
        (is (= [3 4] @rendered-idx))
        (is (= 60.0 (:offset t-corr)))
        (is (str/includes? (:html t-res) "T-3"))
        (is (str/includes? (:html t-res) "T-4"))
        ;; Also reject root with mismatched sum and :extents with mismatched :total
        (is (nil? (vp/admit-extent-index tampered-idx)))
        (is (nil? (vp/admit-extent-index {:extents [20 20 20] :total 999})))
        (is (nil? (vp/admit-extent-index
                    (-> (vp/build-extent-index [20 20 20])
                        (assoc-in [:tree :sum] 999)
                        (assoc :total 999))))))
      ;; R10: Pure EDN O(1)-per-visited-node guarded traversal rejects:
      ;; (1) malformed root branch missing :left/:right,
      ;; (2) deep tampered branch missing :left/:right (valid root, invalid descendant),
      ;; (3) deep tampered leaf whose extents no longer match :sum,
      ;; (4) deep tampered right subtree hit via scroll-anchor, AND
      ;; (5) caller-supplied hostile functions placed in ANY map key — ZERO NPE, ZERO invocations!
      (let [bad-root-branch {:kind :yang.html/extent-index
                             :count 5
                             :total 100.0
                             :tree {:leaf? false :count 5 :sum 100.0}}
            big-500 (vp/build-extent-index (vec (repeat 500 20)))
            leftmost-leaf-path (loop [p [:tree]]
                                 (if (:leaf? (get-in big-500 p))
                                   p
                                   (recur (conj p :left))))
            deep-branch-path (pop leftmost-leaf-path)
            deep-bad-branch (update-in big-500 deep-branch-path #(dissoc % :left :right))
            deep-bad-leaf-sum (assoc-in big-500 (conj leftmost-leaf-path :extents 0) 999.0)
            deep-bad-right (update-in big-500 [:tree :right :right] #(dissoc % :left :right))
            ;; 70-level degenerate left-skewed branch chain exceeding max-extent-tree-depth (64)
            unit-leaf {:leaf? true :count 1 :sum 20.0 :extents [20.0]}
            too-deep-tree (reduce (fn [acc _]
                                    {:leaf? false
                                     :count (+ (:count acc) 1)
                                     :sum (+ (:sum acc) 20.0)
                                     :left acc
                                     :right unit-leaf})
                                  unit-leaf
                                  (range 70))
            too-deep-idx {:kind :yang.html/extent-index
                          :count (:count too-deep-tree)
                          :total (:sum too-deep-tree)
                          :tree too-deep-tree}
            fn-invocations (atom 0)
            hostile-fn (fn [& _]
                         (swap! fn-invocations inc)
                         (throw (ex-info "caller function must never execute during admission or traversal" {})))
            hostile-root-map {:kind :yang.html/extent-index
                              :count 5
                              :total 100.0
                              :tree {:leaf? false :count 5 :sum 100.0 :left hostile-fn :right hostile-fn}
                              :yang.html/verified-token hostile-fn
                              :yang.html/verified-ref hostile-fn
                              :fn hostile-fn}
            hostile-deep-map (assoc-in (assoc big-500
                                              :yang.html/verified-token hostile-fn
                                              :yang.html/verified-ref hostile-fn)
                                       (conj leftmost-leaf-path :extents 0) hostile-fn)]
        (is (>= (count deep-branch-path) 3))
        (is (false? (:leaf? (get-in big-500 deep-branch-path))))
        (is (true? (:leaf? (get-in big-500 leftmost-leaf-path))))
        (is (nil? (vp/admit-extent-index bad-root-branch)))
        (is (nil? (vp/admit-extent-index hostile-root-map)))
        ;; Full-tree public admission rejects deep corruption immediately;
        ;; warm render path catches corruption cleanly during O(log N + V) traversal without NPE!
        (is (nil? (vp/admit-extent-index deep-bad-branch)))
        (is (nil? (vp/admit-extent-index deep-bad-leaf-sum)))
        #?(:clj
           (do
             (is (some? (vp/admit-extent-index-warm deep-bad-branch)))
             (is (some? (vp/admit-extent-index-warm deep-bad-leaf-sum)))))
        (doseq [bad-idx [bad-root-branch
                         deep-bad-branch
                         deep-bad-leaf-sum
                         too-deep-idx
                         hostile-root-map
                         hostile-deep-map]]
          (let [forged-res (html/render
                             [:gui/list {:node-id :forged-list
                                         :item-count 500
                                         :item-extent 20
                                         :extent-index bad-idx
                                         :viewport-offset 0
                                         :viewport-height 60
                                         :row/identity :index
                                         :render-item (fn [i] [:gui/text {:value (str "F-" i)}])}]
                             {:occurrence "occ-forge"})]
            (is (some #(= :yang.html/invalid-extent-index (:code %)) (:diagnostics forged-res)))
            (is (str/includes? (:html forged-res) "F-0"))))
        ;; Deep corrupted branch reached ONLY via scroll-anchor falls back cleanly with zero NPE/CCE
        (let [row-ids (mapv #(str "row-" %) (range 500))
              anchor-res (html/render
                           [:gui/list {:node-id :anchor-corrupt
                                       :gui/id :state/anchor-corrupt
                                       :item-count 500
                                       :item-extent 20
                                       :row-ids row-ids
                                       :extent-index deep-bad-right
                                       :viewport-offset 0
                                       :viewport-height 60
                                       :render-item (fn [i]
                                                      [:gui/text {:row/id (nth row-ids i)
                                                                  :value (nth row-ids i)}])}]
                           {:occurrence "occ-anchor-corrupt"
                            :gui/state {:state/anchor-corrupt {:scroll-anchor ["row-450" 5]}}})]
          (is (some #(= :yang.html/invalid-extent-index (:code %)) (:diagnostics anchor-res)))
          (is (str/includes? (:html anchor-res) "row-450")))
        ;; Caller-supplied hostile function was NEVER executed!
        (is (= 0 @fn-invocations)))
      ;; R11 micro-hardening regressions:
      ;; (1) Branch counts exceeding max-extent-count (e.g. Long/MAX_VALUE + 1) never overflow/throw;
      ;; (2) Oversized 5,000-element single root leaf is rejected in O(1) without scanning extents;
      ;; (3) admit-extent-index & update-extent-index always return canonical 5-key pure EDN maps.
      (let [overflow-count #?(:cljs 9007199254740991
                              :default 9223372036854775807)
            overflow-root-idx {:kind :yang.html/extent-index
                               :chunk-size 32
                               :count 5
                               :total 100.0
                               :tree {:leaf? false
                                      :count 5
                                      :sum 100.0
                                      :left {:leaf? true :count overflow-count :sum 80.0 :extents [80.0]}
                                      :right {:leaf? true :count 1 :sum 20.0 :extents [20.0]}}}
            big-500 (vp/build-extent-index (vec (repeat 500 20)))
            deep-overflow-idx (assoc-in big-500
                                        [:tree :left :left]
                                        {:leaf? false
                                         :count (:count (get-in big-500 [:tree :left :left]))
                                         :sum (:sum (get-in big-500 [:tree :left :left]))
                                         :left {:leaf? true :count overflow-count :sum 1000.0 :extents [1000.0]}
                                         :right {:leaf? true :count 1 :sum 1560.0 :extents [1560.0]}})
            oversized-exts (vec (repeat 5000 20.0))
            oversized-leaf-bad-cs {:kind :yang.html/extent-index
                                   :chunk-size 5000
                                   :count 5000
                                   :total 100000.0
                                   :tree {:leaf? true
                                          :count 5000
                                          :sum 100000.0
                                          :extents oversized-exts}}
            oversized-leaf-valid-cs {:kind :yang.html/extent-index
                                     :chunk-size 32
                                     :count 5000
                                     :total 100000.0
                                     :tree {:leaf? true
                                            :count 5000
                                            :sum 100000.0
                                            :extents oversized-exts}}]
        ;; (1) Overflow counts rejected cleanly (no ArithmeticException)
        (is (nil? (vp/admit-extent-index overflow-root-idx)))
        (doseq [bad-idx [overflow-root-idx deep-overflow-idx]]
          (let [res (html/render
                      [:gui/list {:node-id :overflow-list
                                  :item-count 500
                                  :item-extent 20
                                  :extent-index bad-idx
                                  :viewport-offset 0
                                  :viewport-height 60
                                  :row/identity :index
                                  :render-item (fn [i] [:gui/text {:value (str "OV-" i)}])}]
                      {:occurrence "occ-overflow"})]
            (is (some #(= :yang.html/invalid-extent-index (:code %)) (:diagnostics res)))
            (is (str/includes? (:html res) "OV-0"))))
        ;; (2) Oversized 5,000-element single root leaf rejected in O(1) (zero 5,000-element scan)
        (is (nil? (vp/admit-extent-index oversized-leaf-bad-cs)))
        #?(:clj
           (let [num-checks (atom 0)
                 orig-num @#'vp/valid-extent-number?]
             (with-redefs [vp/valid-extent-number? (fn [x]
                                                     (swap! num-checks inc)
                                                     (orig-num x))]
               (is (nil? (vp/admit-extent-index oversized-leaf-valid-cs)))
               ;; Only checked :total and root :sum — NEVER scanned the 5,000 leaf extents!
               (is (<= @num-checks 2)))))
        (let [res (html/render
                    [:gui/list {:node-id :oversized-leaf-list
                                :item-count 5000
                                :item-extent 20
                                :extent-index oversized-leaf-valid-cs
                                :viewport-offset 0
                                :viewport-height 60
                                :row/identity :index
                                :render-item (fn [i] [:gui/text {:value (str "OS-" i)}])}]
                    {:occurrence "occ-oversized"})]
          (is (some #(= :yang.html/invalid-extent-index (:code %)) (:diagnostics res)))
          (is (str/includes? (:html res) "OS-0")))
        ;; (3) admit-extent-index and update-extent-index strip extra non-canonical caller keys
        (let [extra-calls (atom 0)
              extra-idx (assoc (vp/build-extent-index [20 20 20 20 20])
                               :extra-fn (fn [] (swap! extra-calls inc) :bad)
                               :extra-tag :unwanted)
              admitted (vp/admit-extent-index extra-idx)
              updated (vp/update-extent-index extra-idx 2 45)]
          (is (= #{:kind :chunk-size :count :total :tree} (set (keys admitted))))
          (is (= #{:kind :chunk-size :count :total :tree} (set (keys updated))))
          (is (= 125.0 (:total updated)))
          (is (= 45.0 (vp/extent-index-get updated 2)))
          (is (= 0 @extra-calls)))
        ;; R12: Extra non-canonical key (e.g. caller function) in an UNTOUCHED sibling leaf/branch
        ;; is rejected (nil) by both `admit-extent-index` and `update-extent-index`, with 0 invocations!
        (let [sibling-calls (atom 0)
              sibling-fn (fn [] (swap! sibling-calls inc) :bad)
              idx-64 (vp/build-extent-index (vec (repeat 64 20)))
              tampered-right-leaf (assoc-in idx-64 [:tree :right :extra-fn] sibling-fn)
              idx-128 (vp/build-extent-index (vec (repeat 128 20)))
              tampered-right-branch (assoc-in idx-128 [:tree :right :extra-fn] sibling-fn)]
          (is (true? (:leaf? (get-in idx-64 [:tree :right]))))
          (is (false? (:leaf? (get-in idx-128 [:tree :right]))))
          (is (nil? (vp/admit-extent-index tampered-right-leaf)))
          (is (nil? (vp/update-extent-index tampered-right-leaf 0 25.0)))
          (is (nil? (vp/admit-extent-index tampered-right-branch)))
          (is (nil? (vp/update-extent-index tampered-right-branch 0 25.0)))
          (is (= 0 @sibling-calls))))
      ;; R6 Item #1: Raw :extents index with an anchor that adjusts offset is admitted EXACTLY ONCE!
      #?(:clj
         (let [admit-calls (atom 0)
               orig-admit vp/admit-extent-index
               row-ids (mapv #(str "row-" %) (range 20))
               raw-extents {:extents (vec (repeat 20 25))}
               anchor-list [:gui/list {:node-id :once-list
                                       :gui/id :state/once-list
                                       :item-count 20
                                       :row-ids row-ids
                                       :extent-index raw-extents
                                       :viewport-offset 0
                                       :viewport-height 100
                                       :overscan 1
                                       :render-item (fn [i]
                                                      [:gui/text {:row/id (nth row-ids i)
                                                                  :value (nth row-ids i)}])}]]
           (with-redefs [vp/admit-extent-index (fn [x]
                                                 (swap! admit-calls inc)
                                                 (orig-admit x))]
             (let [res (html/render anchor-list
                                    {:occurrence "occ-once"
                                     :gui/state {:state/once-list {:scroll-anchor ["row-10" 5]}}})
                   corr (get-in (:signals res) ["daoScrollCorrections" "k:state/once-list"])]
               (is (empty? (:diagnostics res)))
               (is (= 1 @admit-calls))
               (is (= 255.0 (:offset corr)))
               (is (str/includes? (:html res) "row-10"))))))
      ;; R3 Item #4: Two sibling virtualized views preserve BOTH entries in daoScrollCorrections
      (let [two-views [:gui/row {:node-id :split-views}
                       [:gui/list {:node-id :v-left :gui/id :state/v-left
                                   :item-count 10 :item-extent 20 :viewport-offset 40 :viewport-height 60
                                   :row/identity :index
                                   :render-item (fn [i] [:gui/text {:value (str "L" i)}])}]
                       [:gui/list {:node-id :v-right :gui/id :state/v-right
                                   :item-count 10 :item-extent 25 :viewport-offset 50 :viewport-height 75
                                   :row/identity :index
                                   :render-item (fn [i] [:gui/text {:value (str "R" i)}])}]]
            two-res (html/render two-views {:occurrence "occ-two"})
            corrs (get (:signals two-res) "daoScrollCorrections")]
        (is (= 40.0 (get-in corrs ["k:state/v-left" :offset])))
        (is (= 50.0 (get-in corrs ["k:state/v-right" :offset]))))
      ;; [stable-row-id intra-row-offset] anchor reconstruction when rows shift
      (let [shifted-ids (into ["new-top-1" "new-top-2"] (map #(str "item-" %) (range 998)))
            anchor-tree [:gui/table {:node-id :anchor-table
                                     :gui/id :state/anchor-table
                                     :columns ["Name"]
                                     :item-count 1000
                                     :row-ids shifted-ids
                                     :extent-index idx0
                                     :viewport-height 160
                                     :overscan 1
                                     :render-item (fn [i]
                                                    [:gui/table-row {:row/id (nth shifted-ids i)}
                                                     [:gui/text {:value (nth shifted-ids i)}]])}]
            anchor-res (html/render anchor-tree
                                    {:occurrence "occ-a"
                                     :gui/state {:state/anchor-table
                                                 {:scroll-anchor ["item-10" 12]}}})
            anchor-corr (get-in (:signals anchor-res) ["daoScrollCorrections" "k:state/anchor-table"])]
        ;; "item-10" is now at index 12 -> prefix offset 6*30 + 6*50 = 480, + intra 12 = 492.0!
        (is (= 492.0 (:offset anchor-corr)))
        (is (= "s:item-10" (:anchorRow anchor-corr)))
        (is (= 12.0 (:intraOffset anchor-corr))))))

  (testing "Finding #6: Missing row IDs emit diagnostic and NO dispatch bindings; wrapper <li> is always keyed; rows inherit container child-ctx"
    (let [;; Missing row IDs without :row/identity :index
          bad-list [:gui/list {:node-id :unkeyed-list
                               :item-count 2
                               :item-extent 30
                               :viewport-height 100
                               :render-item (fn [i] [:gui/row {:on-tap true} [:gui/text {:value (str "Item " i)}]])}]
          bad-res (html/render bad-list {:occurrence "occ-u"})
          ;; List where child owns :node-id AND container is under :focus/scope + :event/intercept #{:pointer}
          scoped-list [:gui/column {:node-id :outer :focus/scope :sidebar :event/intercept #{:pointer}}
                       [:gui/list {:node-id :items
                                   :item-count 2
                                   :item-extent 32
                                   :viewport-height 100
                                   :render-item (fn [i]
                                                  (let [rid (str "row-" i)]
                                                    [:gui/row {:row/id rid :node-id rid :on-tap true}
                                                     [:gui/text {:value rid}]]))}]]
          scoped-res (html/render scoped-list {:occurrence "occ-s"})]
      ;; Unkeyed rows emit diagnostics and zero anon-row dispatch bindings
      (is (= 2 (count (filter #(= :yang.html/missing-stable-row-id (:code %)) (:diagnostics bad-res)))))
      (is (not (str/includes? (:html bad-res) "anon-row-")))
      (is (not (str/includes? (:html bad-res) "data-dao-action=")))
      ;; Every <li> wrapper is keyed with dao-row-*, inner control has distinct dao-node-*,
      ;; and container's :focus/scope and :event/intercept #{:pointer} propagate into virtual rows!
      (let [h (:html scoped-res)
            li-0 (re-find #"<li [^>]*data-dao-row-id=\"s:row-0\"[^>]*>" h)
            inner-0 (re-find #"<button [^>]*data-dao-node=\"s:row-0\"[^>]*>" h)]
        (is (some? li-0))
        (is (str/includes? li-0 (str "id=\"dao-row-" (wire/encode-dom-key "row-0") "\"")))
        (is (some? inner-0))
        (is (str/includes? inner-0 (str "id=\"dao-node-" (wire/encode-dom-key "row-0") "\"")))
        ;; Container :focus/scope propagated to virtual row
        (is (str/includes? inner-0 "data-dao-focus-scope=\"k:sidebar\""))
        ;; Container :event/intercept #{:pointer} suppressed action binding on virtual row
        (is (not (str/includes? inner-0 "data-dao-action=")))
        (is (not (str/includes? inner-0 "data-on:click="))))))

  (testing "R3 Item #1: Two sibling :row/identity :index lists produce distinct row DOM IDs & actions, and <tr> keys from :row/id independently of :node-id"
    (let [tree [:gui/column {:node-id :multi}
                [:gui/list {:node-id :list-a
                            :item-count 2 :item-extent 30 :viewport-height 100
                            :row/identity :index
                            :render-item (fn [i] [:gui/row {:on-tap true} [:gui/text {:value (str "A" i)}]])}]
                [:gui/list {:node-id :list-b
                            :item-count 2 :item-extent 30 :viewport-height 100
                            :row/identity :index
                            :render-item (fn [i] [:gui/row {:on-tap true} [:gui/text {:value (str "B" i)}]])}]
                [:gui/table {:node-id :tbl-distinct
                             :columns ["Item"]
                             :item-count 1 :item-extent 30 :viewport-height 100
                             :render-item (fn [_]
                                            [:gui/table-row {:row/id "logical-row-9"
                                                             :node-id :dispatch-target-9
                                                             :on-tap true}
                                             [:gui/text {:value "Cell 9"}]])}]]
          res (html/render tree {:occurrence "occ-id"})
          h (:html res)
          li-ids (mapv second (re-seq #"<li [^>]*id=\"(dao-row-[^\"]+)\"" h))
          li-actions (mapv #(:node-id (wire/decode-action-url (second %)))
                           (re-seq #"<li [^>]*data-dao-action=\"([^\"]+)\"" h))
          tr-el (re-find #"<tr [^>]*data-dao-row-id=\"s:logical-row-9\"[^>]*>" h)]
      ;; All 4 index-keyed rows across :list-a and :list-b have distinct DOM IDs and decoded targets!
      (is (= 4 (count li-ids)))
      (is (= 4 (count (set li-ids))))
      (is (= [[:row-index :list-a 0] [:row-index :list-a 1]
              [:row-index :list-b 0] [:row-index :list-b 1]]
             li-actions))
      ;; <tr> wrapper ID comes strictly from :row/id ("logical-row-9"), while dispatch target is :dispatch-target-9!
      (is (some? tr-el))
      (is (str/includes? tr-el (str "id=\"dao-row-" (wire/encode-dom-key "logical-row-9") "\"")))
      (is (str/includes? tr-el "data-dao-node=\"k:dispatch-target-9\""))
      (is (= :dispatch-target-9
             (:node-id (wire/decode-action-url (second (re-find #"data-dao-action=\"([^\"]+)\"" tr-el)))))))

    (testing "R4 Item #1: Two sibling :row/identity :index lists WITHOUT :node-id sharing one :gui/id emit diagnostics, omit dispatch bindings, and use distinct path-qualified DOM wrapper IDs"
      (let [tree [:gui/column {:node-id :root}
                  [:gui/list {:gui/id :shared/list-state
                              :item-count 2 :item-extent 25 :viewport-height 100
                              :row/identity :index
                              :render-item (fn [i] [:gui/row {:on-tap true} [:gui/text {:value (str "L1-" i)}]])}]
                  [:gui/list {:gui/id :shared/list-state
                              :item-count 2 :item-extent 25 :viewport-height 100
                              :row/identity :index
                              :render-item (fn [i] [:gui/row {:on-tap true} [:gui/text {:value (str "L2-" i)}]])}]]
            res (html/render tree {:occurrence "occ-shared"})
            h (:html res)
            li-ids (mapv second (re-seq #"<li [^>]*id=\"(dao-row-[^\"]+)\"" h))
            missing-diags (filter #(= :yang.html/missing-node-id (:code %)) (:diagnostics res))]
        ;; Diagnostics emitted for all 4 rows lacking container :node-id
        (is (= 4 (count missing-diags)))
        ;; Zero dispatch bindings emitted without container :node-id
        (is (not (str/includes? h "data-dao-action=")))
        (is (not (str/includes? h "data-on:click=")))
        ;; All 4 <li> wrapper DOM IDs are distinct across the two sibling lists!
        (is (= 4 (count li-ids)))
        (is (= 4 (count (set li-ids))))))))


(deftest virtualized-reorder-sort-stable-logical-row-identity-test
  (testing "Reorder/sort on virtualized :gui/table keeps selection, focus, editing state, and action attribution on original stable logical row"
    (let [rows-initial [{:id "row-alpha" :edit-id :edit/alpha :name "Alpha" :score 10}
                        {:id "row-beta"  :edit-id :edit/beta  :name "Beta"  :score 90}
                        {:id "row-gamma" :edit-id :edit/gamma :name "Gamma" :score 30}
                        {:id "row-delta" :edit-id :edit/delta :name "Delta" :score 50}]
          rows-sorted (vec (sort-by (comp - :score) rows-initial))
          make-table (fn [rows]
                       [:gui/table {:node-id :scores-table
                                    :gui/id :state/scores
                                    :columns ["Name" "Notes"]
                                    :item-count (count rows)
                                    :item-extent 40
                                    :viewport-offset 0
                                    :viewport-height 200
                                    :overscan 1
                                    :render-item
                                    (fn [i]
                                      (let [{:keys [id edit-id name]} (nth rows i)]
                                        [:gui/table-row {:row/id id
                                                         :on-tap true
                                                         :gui/focusable true}
                                         [:gui/text {:value name}]
                                         [:gui/text-input {:node-id (str "input-" id)
                                                           :gui/id edit-id}]]))}])
          sctx {:occurrence "occ-sort"
                :focus-id "row-beta"
                :gui/state {:state/scores {:selection {:mode :single :selected #{"row-beta"}}}
                            :edit/beta {:value "Draft note for Beta"}
                            :edit/delta {:value "Delta note"}}}
          before-res (html/render (make-table rows-initial) sctx)
          after-res  (html/render (make-table rows-sorted) sctx)
          extract-tr (fn [html-str row-id]
                       (re-find (re-pattern (str "<tr [^>]*data-dao-row-id=\"s:" row-id "\"[^>]*>.*?</tr>"))
                                html-str))
          beta-before (extract-tr (:html before-res) "row-beta")
          beta-after  (extract-tr (:html after-res) "row-beta")
          delta-after (extract-tr (:html after-res) "row-delta")]
      (is (empty? (:diagnostics before-res)))
      (is (empty? (:diagnostics after-res)))
      (is (str/includes? beta-before "data-dao-row-index=\"1\""))
      (is (str/includes? beta-after  "data-dao-row-index=\"0\""))
      (is (str/includes? delta-after "data-dao-row-index=\"1\""))
      ;; Selection, focus, editing state, and decoded action target stay on row-beta
      (is (str/includes? beta-after "aria-selected=\"true\""))
      (is (not (str/includes? delta-after "aria-selected=\"true\"")))
      (is (str/includes? beta-after "data-dao-focused=\"true\""))
      (is (not (str/includes? delta-after "data-dao-focused=\"true\"")))
      (is (str/includes? beta-after "value=\"Draft note for Beta\""))
      (is (str/includes? delta-after "value=\"Delta note\""))
      (let [beta-act (second (re-find #"data-dao-action=\"([^\"]+)\"" beta-after))
            delta-act (second (re-find #"data-dao-action=\"([^\"]+)\"" delta-after))]
        (is (= "row-beta" (:node-id (wire/decode-action-url beta-act))))
        (is (= "row-delta" (:node-id (wire/decode-action-url delta-act))))))))


;; =============================================================================
;; 5. Structural Modal Stack, Scoped Focus Order & Effective Interception (Findings #4 & #5)
;; =============================================================================

(deftest scoped-focus-total-order-and-no-negative-tabindex-test
  (testing "Negative, tied, and nil :focus/order follow exact §6.2 total order with ZERO negative HTML tabindex"
    (let [tree [:gui/column {:node-id :panel :focus/scope :toolbar}
                [:gui/button {:node-id :nil-z :focus/order nil :label "Nil Z"}]
                [:gui/button {:node-id :tie-b :focus/order 2 :label "Tie B"}]
                [:gui/button {:node-id :neg-small :focus/order -9007199254740991 :label "Min Safe"}]
                [:gui/button {:node-id :pos-10 :focus/order 10 :label "Ten"}]
                [:gui/button {:node-id :neg-5 :focus/order -5 :label "Neg 5"}]
                [:gui/button {:node-id :tie-a :focus/order 2 :label "Tie A"}]
                [:gui/button {:node-id "tie-str" :focus/order 2 :label "Tie Str"}]
                [:gui/button {:node-id :zero :focus/order 0 :label "Zero"}]
                [:gui/button {:node-id :nil-a :focus/order nil :label "Nil A"}]
                [:gui/button {:node-id :bad-order :focus/order 9007199254740992 :label "Bad"}]]
          res (html/render tree {:occurrence "occ-f" :focus-id :neg-5})
          h (:html res)]
      (is (= [:neg-small :neg-5 :zero "tie-str" :tie-a :tie-b :pos-10 :nil-a :nil-z]
             (mapv :node-id (:focus-order res))))
      ;; ZERO negative tabindex anywhere!
      (is (not (re-find #"tabindex=\"-" h)))
      (is (every? #(zero? (:tab-index %)) (:focus-order res)))
      (is (= :zero (html/tab-step res :neg-5 :forward :toolbar)))
      (is (= :neg-small (html/tab-step res :neg-5 :reverse :toolbar)))
      (is (= :neg-small (html/tab-step res :nil-z :forward :toolbar)))
      (is (= :nil-z (html/tab-step res :neg-small :reverse :toolbar))))))


(deftest structural-modal-stack-empty-traps-cycles-and-interception-test
  (testing "Finding #4 & #5: Nested modal wins over outer trap regardless of :focus/order; background is inert; explicit scope cannot bypass trap"
    (let [nested-tree
          [:gui/column {:node-id :page :focus/scope :main}
           [:gui/button {:node-id :bg-btn :focus/order 1 :on-tap true :label "Background"}]
           [:gui/overlay {:node-id :outer-modal
                          :op/precedence 10
                          :focus/scope :outer
                          :focus/cycle-root :outer-modal
                          :focus/trap? true
                          :focus/restore-id :bg-btn}
            ;; Outer button has MUCH HIGHER :focus/order (999) than inner modal buttons!
            [:gui/button {:node-id :outer-high :focus/order 999 :on-tap true :label "Outer High"}]
            [:gui/overlay {:node-id :inner-modal
                           :op/precedence 20
                           :focus/scope :inner
                           :focus/cycle-root :inner-modal
                           :focus/trap? true
                           :focus/restore-id :outer-high}
             [:gui/button {:node-id :inner-a :focus/order 1 :on-tap true :label "Inner A"}]
             [:gui/button {:node-id :inner-b :focus/order 2 :focus/default? true :on-tap true :label "Inner B"}]]]]
          res (html/render nested-tree {:occurrence "occ-nest"})
          h (:html res)]
      ;; Inner modal wins structurally despite outer-high having :focus/order 999!
      (is (= :inner-modal (get-in res [:focus-model :active-trap :id])))
      (is (= [:inner-a :inner-b] (mapv :node-id (html/scoped-focus-order res))))
      ;; Explicit scope (:main or :outer) CANNOT bypass active inner modal trap!
      (is (= [] (html/scoped-focus-order res :main)))
      (is (= [] (html/scoped-focus-order res :outer)))
      ;; Restoration while inner modal is active cannot select obscured :bg-btn!
      (is (= :inner-b (html/restore-focus-target res :bg-btn)))
      ;; Reverse entry honors :focus/default? (:inner-b)
      (is (= :inner-b (html/tab-step res nil :forward)))
      (is (= :inner-b (html/tab-step res nil :reverse)))
      ;; Effective HTML enforcement: background & outer controls are `inert`, ZERO negative tabindex, pointer actions suppressed!
      (is (not (re-find #"tabindex=\"-" h)))
      (let [bg-el (re-find #"<button [^>]*data-dao-node=\"k:bg-btn\"[^>]*>" h)
            outer-el (re-find #"<button [^>]*data-dao-node=\"k:outer-high\"[^>]*>" h)
            inner-el (re-find #"<button [^>]*data-dao-node=\"k:inner-a\"[^>]*>" h)]
        (is (str/includes? bg-el "inert"))
        (is (not (str/includes? bg-el "tabindex=")))
        (is (not (str/includes? bg-el "data-dao-action=")))
        (is (str/includes? outer-el "inert"))
        (is (not (str/includes? outer-el "tabindex=")))
        (is (not (str/includes? outer-el "data-dao-action=")))
        (is (not (str/includes? inner-el "inert")))
        (is (str/includes? inner-el "tabindex=\"0\""))
        (is (str/includes? inner-el "data-dao-action=")))
      ;; After dismissing inner modal (outer modal still active), restoration lands on :outer-high (never background!)
      (let [outer-only-tree (update-in nested-tree [3] pop)
            after-inner-dismiss (html/render outer-only-tree {:occurrence "occ-nest-2"})]
        (is (= :outer-modal (get-in after-inner-dismiss [:focus-model :active-trap :id])))
        (is (= :outer-high (html/restore-focus-target after-inner-dismiss :outer-high)))
        (is (= :outer-high (html/restore-focus-target after-inner-dismiss :bg-btn))))
      ;; After dismissing outer modal too, restoration lands on :bg-btn!
      (let [page-only (pop nested-tree)
            after-all-dismiss (html/render page-only {:occurrence "occ-nest-3"})]
        (is (nil? (get-in after-all-dismiss [:focus-model :active-trap :id])))
        (is (= :bg-btn (html/restore-focus-target after-all-dismiss :bg-btn :main))))))

  (testing "Finding #4: Empty modal trap still traps focus and makes background inert"
    (let [tree [:gui/column {:node-id :page :focus/scope :main}
                [:gui/button {:node-id :bg :on-tap true :label "BG"}]
                [:gui/overlay {:node-id :empty-modal
                               :op/precedence 10
                               :focus/cycle-root :empty-modal
                               :focus/trap? true}
                 [:gui/text {:value "Loading..."}]]]
          res (html/render tree {:occurrence "occ-empty"})]
      (is (= :empty-modal (get-in res [:focus-model :active-trap :id])))
      (is (= [] (html/scoped-focus-order res)))
      (is (= [] (html/scoped-focus-order res :main)))
      (is (nil? (html/tab-step res nil :forward)))
      (is (str/includes? (re-find #"<button [^>]*data-dao-node=\"k:bg\"[^>]*>" (:html res)) "inert"))))

  (testing "Finding #4 & #5: Non-trapped cycle root, claimed :tab key, and :event/intercept #{:keyboard :pointer}"
    (let [tree [:gui/column {:node-id :root :focus/scope :main}
                [:gui/button {:node-id :outside-btn :focus/order 1 :on-tap true :label "Outside"}]
                [:gui/row {:node-id :toolbar-cycle :focus/cycle-root :toolbar-cycle}
                 [:gui/button {:node-id :tb-1 :focus/order 10 :on-tap true :label "TB1"}]
                 [:gui/text-input {:node-id :tb-editor
                                   :gui/id :tb/ed
                                   :focus/order 20
                                   :focus/consumes-keys #{:tab :arrows}}]
                 [:gui/button {:node-id :tb-2 :focus/order 30 :on-tap true :label "TB2"}]]
                [:gui/column {:node-id :kbd-blocked :event/intercept #{:keyboard}}
                 [:gui/button {:node-id :kb-btn :on-tap true :label "No Kbd"}]]
                [:gui/column {:node-id :ptr-blocked :event/intercept #{:pointer}}
                 [:gui/button {:node-id :pt-btn :on-tap true :label "No Ptr"}]
                 [:gui/button {:node-id :pt-link :href "/safe" :label "No Link"}]]]
          res (html/render tree {:occurrence "occ-cyc"})
          h (:html res)]
      ;; Claimed :tab keeps focus on :tb-editor
      (is (= :tb-editor (html/tab-step res :tb-editor :forward)))
      (is (= :tb-editor (html/tab-step res :tb-editor :reverse)))
      ;; Non-trapped cycle wraps within :toolbar-cycle when stepping from :tb-2
      (is (= :tb-1 (html/tab-step res :tb-2 :forward)))
      (is (= :tb-2 (html/tab-step res :tb-1 :reverse)))
      ;; Keyboard-intercepted native button has `inert` and no tabindex="0"
      (let [kb-btn (re-find #"<button [^>]*data-dao-node=\"k:kb-btn\"[^>]*>" h)]
        (is (str/includes? kb-btn "inert"))
        (is (not (str/includes? kb-btn "tabindex="))))
      ;; Pointer-intercepted descendants suppress data-on:click, data-dao-action, and href, and have pointer-events: none
      (let [pt-btn (re-find #"<button [^>]*data-dao-node=\"k:pt-btn\"[^>]*>" h)
            pt-link (re-find #"<a [^>]*data-dao-node=\"k:pt-link\"[^>]*>" h)]
        (is (not (str/includes? pt-btn "data-on:click=")))
        (is (not (str/includes? pt-btn "data-dao-action=")))
        (is (str/includes? pt-btn "pointer-events: none"))
        (is (not (str/includes? pt-link "href="))))))

  (testing "R3 Item #2 & #3: Scoped tab-step without explicit scope, traps inside seq children, explicit clear signals, and out-of-trap focus filtering"
    ;; Scoped traversal without explicit scope arg: left A (1) -> right B (2) -> left C (3) stays in :left [A, C]
    (let [split-tree [:gui/row {:node-id :root}
                      [:gui/column {:node-id :left-pane :focus/scope :left}
                       [:gui/button {:node-id :A :focus/order 1 :label "A"}]
                       [:gui/button {:node-id :C :focus/order 3 :label "C"}]]
                      [:gui/column {:node-id :right-pane :focus/scope :right}
                       [:gui/button {:node-id :B :focus/order 2 :label "B"}]]]
          split-res (html/render split-tree)]
      (is (= :C (html/tab-step split-res :A :forward)))
      (is (= :A (html/tab-step split-res :C :forward)))
      (is (= :C (html/tab-step split-res :A :reverse)))
      (is (= :B (html/tab-step split-res :B :forward)))
      ;; R3 Item #3: Explicit clear signals when no modal trap and no focus ID
      (is (contains? (:signals split-res) "daoActiveTrap"))
      (is (nil? (get (:signals split-res) "daoActiveTrap")))
      (is (contains? (:signals split-res) "daoFocusId"))
      (is (nil? (get (:signals split-res) "daoFocusId"))))
    ;; R4 Item #2: Default (nil) scope node A does NOT tab into named :sidebar node B!
    (let [default-scope-tree [:gui/row {:node-id :root}
                              [:gui/button {:node-id :A :focus/order 1 :label "A"}]
                              [:gui/column {:node-id :side :focus/scope :sidebar}
                               [:gui/button {:node-id :B :focus/order 2 :label "B"}]]
                              [:gui/button {:node-id :C :focus/order 3 :label "C"}]]
          res (html/render default-scope-tree)]
      (is (= :C (html/tab-step res :A :forward)))
      (is (= :A (html/tab-step res :C :forward)))
      (is (= :C (html/tab-step res :A :reverse)))
      (is (= :B (html/tab-step res :B :forward))))
    ;; Empty page emits explicit daoFocusOrder: []
    (let [empty-res (html/render [:gui/column {:node-id :empty} [:gui/text {:value "No controls"}]])]
      (is (= [] (get (:signals empty-res) "daoFocusOrder")))
      (is (nil? (get (:signals empty-res) "daoActiveTrap")))
      (is (nil? (get (:signals empty-res) "daoFocusId"))))
    ;; R3 Item #2 & #3: Trap nested inside a Clojure sequence child + out-of-trap focus-id filtered out!
    (let [seq-tree [:gui/column {:node-id :root :focus/scope :main}
                    [:gui/button {:node-id :bg-btn :on-tap true :label "BG"}]
                    (list [:gui/overlay {:node-id :seq-modal
                                         :op/precedence 10
                                         :focus/cycle-root :seq-modal
                                         :focus/trap? true}
                           [:gui/button {:node-id :seq-ok :on-tap true :label "OK"}]])]
          res (html/render seq-tree {:focus-id :bg-btn})]
      (is (= :seq-modal (get-in res [:focus-model :active-trap :id])))
      (is (= [:seq-ok] (mapv :node-id (html/scoped-focus-order res))))
      ;; Out-of-trap requested :bg-btn is NOT published in daoFocusId or data-dao-focus-target!
      (is (nil? (get (:signals res) "daoFocusId")))
      (is (not (str/includes? (:html res) "data-dao-focus-target=")))
      (is (str/includes? (re-find #"<button [^>]*data-dao-node=\"k:bg-btn\"[^>]*>" (:html res)) "inert")))))


;; =============================================================================
;; 6. 4-Boundary XSS / Injection, Pre-Trim URL Controls & Backslashes (Findings #1 & #2)
;; =============================================================================

(deftest four-boundary-escaping-url-and-sse-framing-test
  (testing "Boundary 1: HTML breakout & static Datastar expressions"
    (let [evil-id "\" onclick=\"alert(1)"
          evil-text "<script>alert('xss')</script> & \"quotes\""
          tree [:gui/button {:node-id evil-id
                             :on-tap true
                             :a11y/label evil-text
                             :label evil-text}]
          res (html/render tree {:occurrence "occ'\"<>"})
          h (:html res)]
      (is (not (str/includes? h "<script>")))
      (is (not (str/includes? h "onclick=\"alert(1)\"")))
      (is (str/includes? h "&lt;script&gt;alert(&#39;xss&#39;)&lt;/script&gt; &amp; &quot;quotes&quot;"))
      (is (str/includes? h "data-on:click=\"@post(el.dataset.daoAction)\""))))

  (testing "Finding #2 (Boundary 2): Pre-trim ASCII control rejection & backslash rejection across img src, link href, and slot poster"
    (let [tree [:gui/column {:node-id :urls}
                ;; Leading/trailing ASCII controls BEFORE trimming
                [:gui/button {:node-id :ctrl-lead-link :href "\nhttps://example.com/a" :label "LeadLF"}]
                [:gui/button {:node-id :ctrl-trail-link :href "https://example.com/a\r" :label "TrailCR"}]
                [:gui/image {:node-id :ctrl-tab-img :src "\t/assets/icon.png" :alt "TabImg"}]
                [:gui/viewport-3d {:node-id :ctrl-poster :poster "\u0000/posters/p.png" :summary "VP"}]
                ;; Authority-changing backslashes in relative paths & http authority
                [:gui/button {:node-id :bs-link :href "/\\evil.example/x" :label "BSLink"}]
                [:gui/image {:node-id :bs-img :src "/images\\evil.png" :alt "BSImg"}]
                [:gui/viewport-3d {:node-id :bs-poster :poster "/\\evil.example/p.png" :summary "BSPoster"}]
                ;; Disallowed schemes & protocol-relative
                [:gui/button {:node-id :js-link :href "JaVaScRiPt:alert(1)" :label "JS"}]
                [:gui/button {:node-id :data-link :href "data:text/html,<b>x</b>" :label "Data"}]
                [:gui/button {:node-id :proto-link :href "//evil.example/x" :label "Proto"}]
                ;; Valid allowlisted URLs
                [:gui/button {:node-id :ok-https :href "https://datom.world/docs?a=1&b=2" :label "OK"}]
                [:gui/image {:node-id :ok-rel :src "/assets/icon.png" :alt "OKImg"}]
                [:gui/viewport-3d {:node-id :ok-poster :poster "/posters/scene.png" :summary "OKVP"}]]
          res (html/render tree {:occurrence "occ/1?x=2&y=3"})
          h (:html res)
          url-diags (filter #(= :yang.html/disallowed-url-scheme (:code %)) (:diagnostics res))]
      ;; All 10 bad URLs rejected
      (is (= 10 (count url-diags)))
      (is (not (str/includes? (str/lower-case h) "javascript:")))
      (is (not (str/includes? h "evil.example")))
      (is (not (str/includes? h "images\\evil.png")))
      (is (not (str/includes? h "data:text/html")))
      ;; All 3 valid URLs preserved
      (is (str/includes? h "href=\"https://datom.world/docs?a=1&amp;b=2\""))
      (is (str/includes? h "src=\"/assets/icon.png\""))
      (is (str/includes? h "src=\"/posters/scene.png\""))))

  (testing "Boundary 3: CSS injection rejection"
    (let [tree [:gui/column {:node-id :styled
                             :color "red; background: url(https://evil.com/x)"
                             :font-family "Arial; } body { display: none"
                             :width "10px; expression(alert(1))"
                             :style "position:fixed;background:url(javascript:alert(1))"
                             :gui/style {:fill "URL(https://evil.com/p.png)"
                                         :evil-prop "123"
                                         :opacity 0.5
                                         :hover {:fill "EXPRESSION(alert(1))"}}}]
          res (html/render tree)
          h (:html res)
          style-diags (filter #(= :yang.html/invalid-style-value (:code %)) (:diagnostics res))]
      (is (>= (count style-diags) 6))
      (is (not (str/includes? (str/lower-case h) "url(")))
      (is (not (str/includes? (str/lower-case h) "expression(")))
      (is (not (str/includes? h "evil-prop")))
      (is (str/includes? h "opacity: 0.5"))))

  (testing "Boundary 4: Multiline SSE framing prevents \\r\\n / \\r / \\n injection"
    (let [payload "<div>line1\r\nevent: datastar-execute-script\r\ndata: script alert(1)\rline4\nline5</div>"
          framed (wire/format-sse-patch payload)
          lines (str/split framed #"\n" -1)]
      (is (not (str/includes? framed "\r")))
      (is (str/ends-with? framed "\n\n"))
      (is (= "event: datastar-patch-elements" (first lines)))
      (let [body-lines (subvec lines 1 (- (count lines) 2))]
        (is (= 5 (count body-lines)))
        (is (every? #(str/starts-with? % "data: elements ") body-lines))
        (is (not (some #(str/starts-with? % "event:") body-lines)))))
    (let [sig-frame (wire/format-sse-signals {:msg "a\r\nevent: injected\nb" :count 3})
          sig-lines (str/split sig-frame #"\n" -1)]
      (is (not (str/includes? sig-frame "\r")))
      (is (= "event: datastar-patch-signals" (nth sig-lines 0)))
      (is (= "data: signals {\"count\":3,\"msg\":\"a\\r\\nevent: injected\\nb\"}" (nth sig-lines 1))))))


;; =============================================================================
;; 7. Declarative Attachment-Specific :gui/surface vs GPU-Only Nodes (Finding #10)
;; =============================================================================

(deftest gpu-only-nodes-vs-declarative-gui-surface-test
  (testing "GPU-only nodes emit :yang.html/unsupported-gpu-node + stable data-ignore-morph slot with fallback"
    (let [tree [:gui/column {:node-id :scene-root}
                [:gui/viewport-3d {:node-id :vp-main
                                   :width 640 :height 480
                                   :poster "/posters/scene.png"
                                   :summary "3D CAD Viewport"}]
                [:gui/diegetic-3d {:target/id :hud-panel
                                   :summary "Diegetic HUD"}]
                [:gui/world-anchor {:node-id :health-anchor
                                    :fallback [:gui/text {:value "HP 100"}]}]
                [:gui/foreign-surface {:foreign/id :cef-browser
                                       :summary "Embedded WebView"}]]
          res (html/render tree)
          h (:html res)
          gpu-diags (filter #(= :yang.html/unsupported-gpu-node (:code %)) (:diagnostics res))]
      (is (= 4 (count gpu-diags)))
      (is (= 4 (count (re-seq #"data-ignore-morph" h))))
      (is (str/includes? h (str "id=\"dao-slot-" (wire/encode-dom-key :vp-main) "\"")))
      (is (str/includes? h "data-dao-slot=\"k:vp-main\""))
      (is (str/includes? h "src=\"/posters/scene.png\""))
      (is (str/includes? h "HP 100"))))

  (testing "Finding #10: :gui/surface is 100% declarative (refuses host callbacks), slot-keyed mount overrides built-in contributor, and optional surfaces emit ZERO warning"
    (let [callback-invoked? (atom false)
          tree [:gui/column {:node-id :surfaces}
                ;; Built-in SVG contributor (unmounted) -> lowers cleanly with 0 diagnostics
                [:gui/surface {:node-id :chart-svg
                               :surface/kind :html/svg
                               :width 200 :height 100
                               :a11y/label "Revenue sparkline"
                               :svg/shapes [{:shape :rect :x 0 :y 0 :width 200 :height 100 :fill "#f8fafc"}
                                            {:shape :line :x1 0 :y1 80 :x2 200 :y2 20 :stroke "#2563eb" :stroke-width 2}]}]
                ;; Built-in canvas contributor BUT explicitly mounted via :mounted-slots -> mount takes precedence!
                [:gui/surface {:node-id :mounted-canvas
                               :surface/kind :html/canvas
                               :width 320 :height 240
                               :summary "Mounted GPU canvas fallback"}]
                ;; Unrelated canvas surface -> NOT marked mounted just because :mounted-canvas is mounted!
                [:gui/surface {:node-id :unmounted-canvas
                               :surface/kind :html/canvas
                               :width 320 :height 240
                               :summary "Plain HTML canvas"}]
                ;; Declarative custom contributor map preserves surface common metadata (:node-id, :a11y/label, :width)
                [:gui/surface {:node-id :custom-heatmap
                               :surface/kind :app/heatmap
                               :width 400
                               :a11y/label "Thermal heatmap"}]
                ;; Host callback in :surface-contributors is REFUSED (never invoked!)
                [:gui/surface {:node-id :cb-surface
                               :surface/kind :app/evil-cb
                               :summary "Safe fallback"}]
                ;; Optional unresolved surface emits ZERO unsupported diagnostic
                [:gui/surface {:node-id :opt-surface
                               :surface/kind :app/optional-shader
                               :summary "Optional fallback"}]
                ;; Required unresolved surface emits :yang.html/unsupported-surface-realization
                [:gui/surface {:node-id :req-surface
                               :surface/kind :app/wgsl-raymarcher
                               :realization :required
                               :summary "Raymarcher unavailable"}]]
          res (html/render tree {:mounted-slots #{:mounted-canvas}
                                 :surface-contributors
                                 {:app/heatmap {:mode :hiccup
                                                :hiccup [:gui/text {:value "Declarative heatmap"}]}
                                  :app/evil-cb (fn [_ _]
                                                 (reset! callback-invoked? true)
                                                 [:gui/text {:value "SHOULD NEVER RUN"}])}})
          h (:html res)]
      ;; Host callback was NEVER invoked and emitted :yang.html/disallowed-surface-callback
      (is (false? @callback-invoked?))
      (is (not (str/includes? h "SHOULD NEVER RUN")))
      (is (= [:yang.html/disallowed-surface-callback :yang.html/unsupported-surface-realization]
             (mapv :code (:diagnostics res))))
      ;; ZERO :unsupported-gpu-node diagnostics on any :gui/surface
      (is (not (some #(= :yang.html/unsupported-gpu-node (:code %)) (:diagnostics res))))
      ;; Built-in SVG lowered cleanly
      (is (str/includes? h "<svg "))
      (is (str/includes? h "<title>Revenue sparkline</title>"))
      ;; Explicitly mounted :mounted-canvas takes precedence over built-in :html/canvas -> dual-attach slot!
      (is (re-find #"<div [^>]*data-dao-slot=\"k:mounted-canvas\"[^>]*data-dao-surface-mounted=\"true\"[^>]*data-ignore-morph" h))
      ;; Unrelated :unmounted-canvas still renders as <canvas> (NOT globally mounted!)
      (is (re-find #"<canvas [^>]*data-dao-node=\"k:unmounted-canvas\"" h))
      ;; Declarative custom contributor preserved surface metadata (:node-id, :a11y/label, :width)
      (let [hm (re-find #"<div [^>]*data-dao-node=\"k:custom-heatmap\"[^>]*>" h)]
        (is (some? hm))
        (is (str/includes? hm "aria-label=\"Thermal heatmap\""))
        (is (str/includes? hm "width: 400px"))
        (is (str/includes? h "Declarative heatmap")))
      ;; Optional unresolved surface produced fallback with ZERO warning diagnostic
      (is (str/includes? h "Optional fallback"))
      ;; Required unresolved surface produced fallback + :unsupported-surface-realization diagnostic
      (is (str/includes? h "Raymarcher unavailable"))))

  (testing "R3 Item #7 + R4 Item #5: Required surface with missing OR unlowerable {:mode :hiccup} contributor routes through fallback + required-realization diagnostic"
    (doseq [contrib [{:mode :hiccup}
                     {:mode :hiccup :tree [:gui/nonexistent-widget {}]}
                     {:mode :hiccup :hiccup [:gui/column {} [:gui/nonexistent-child {}]]}]]
      (let [tree [:gui/surface {:node-id :broken-req
                                :surface/kind :app/bad-hiccup
                                :realization :required
                                :summary "Fallback for broken contributor"}]
            res (html/render tree {:surface-contributors {:app/bad-hiccup contrib}})
            codes (set (map :code (:diagnostics res)))]
        (is (contains? codes :yang.html/invalid-surface-contributor))
        (is (contains? codes :yang.html/unsupported-surface-realization))
        (is (not (str/includes? (:html res) "dg-unknown")))
        (is (str/includes? (:html res) "data-dao-slot=\"k:broken-req\""))
        (is (str/includes? (:html res) "data-ignore-morph"))
        (is (str/includes? (:html res) "Fallback for broken contributor")))))

  (testing "R5 Item #3: Direct self-recursive and mutual A->B->A surface contributors do NOT overflow stack and route to fallback + diagnostics"
    ;; Direct self-cycle: :app/self -> :app/self
    (let [self-res (html/render
                     [:gui/surface {:node-id :self-surf
                                    :surface/kind :app/self
                                    :realization :required
                                    :summary "Self-cycle fallback"}]
                     {:surface-contributors
                      {:app/self {:mode :hiccup
                                  :hiccup [:gui/column {}
                                           [:gui/surface {:node-id :inner-self
                                                          :surface/kind :app/self}]]}}})
          self-codes (set (map :code (:diagnostics self-res)))]
      (is (contains? self-codes :yang.html/recursive-surface-contributor))
      (is (contains? self-codes :yang.html/unsupported-surface-realization))
      (is (str/includes? (:html self-res) "data-dao-slot=\"k:self-surf\""))
      (is (str/includes? (:html self-res) "data-ignore-morph"))
      (is (str/includes? (:html self-res) "Self-cycle fallback")))
    ;; Mutual cycle: :app/cycle-a -> :app/cycle-b -> :app/cycle-a
    (let [mutual-res (html/render
                       [:gui/surface {:node-id :mutual-surf
                                      :surface/kind :app/cycle-a
                                      :realization :required
                                      :summary "Mutual-cycle fallback"}]
                       {:surface-contributors
                        {:app/cycle-a {:mode :hiccup
                                       :hiccup [:gui/surface {:node-id :mid-b
                                                              :surface/kind :app/cycle-b}]}
                         :app/cycle-b {:mode :hiccup
                                       :hiccup [:gui/column {}
                                                [:gui/surface {:node-id :back-a
                                                               :surface/kind :app/cycle-a}]]}}})
          mutual-codes (set (map :code (:diagnostics mutual-res)))]
      (is (contains? mutual-codes :yang.html/recursive-surface-contributor))
      (is (contains? mutual-codes :yang.html/unsupported-surface-realization))
      (is (str/includes? (:html mutual-res) "data-dao-slot=\"k:mutual-surf\""))
      (is (str/includes? (:html mutual-res) "data-ignore-morph"))
      (is (str/includes? (:html mutual-res) "Mutual-cycle fallback")))
    ;; R6 Item #3: Canvas contributor whose :fallback references the same surface (and self-referencing surface :fallback)
    (let [canvas-res (html/render
                       [:gui/surface {:node-id :canvas-cycle
                                      :surface/kind :app/cyclic-canvas
                                      :realization :required
                                      :summary "Safe canvas fallback"}]
                       {:surface-contributors
                        {:app/cyclic-canvas
                         {:mode :canvas
                          :width 200 :height 100
                          :fallback [:gui/surface {:node-id :inner-canvas
                                                   :surface/kind :app/cyclic-canvas}]}}})
          canvas-codes (set (map :code (:diagnostics canvas-res)))
          own-fb-res (html/render
                       [:gui/surface {:node-id :own-fb-cycle
                                      :surface/kind :app/missing-kind
                                      :realization :required
                                      :summary "Safe own summary"
                                      :fallback [:gui/surface {:node-id :own-fb-cycle
                                                               :surface/kind :app/missing-kind}]}])
          own-fb-codes (set (map :code (:diagnostics own-fb-res)))]
      (is (contains? canvas-codes :yang.html/recursive-surface-contributor))
      (is (contains? canvas-codes :yang.html/unsupported-surface-realization))
      (is (str/includes? (:html canvas-res) "data-dao-slot=\"k:canvas-cycle\""))
      (is (str/includes? (:html canvas-res) "Safe canvas fallback"))
      (is (contains? own-fb-codes :yang.html/recursive-surface-contributor))
      (is (contains? own-fb-codes :yang.html/unsupported-surface-realization))
      (is (str/includes? (:html own-fb-res) "Safe own summary")))
    ;; R7 Item #2: (a) nil contributor registry key is NEVER looked up (no StackOverflowError);
    ;; (b) two nested explicitly mounted slots with distinct :node-id and same :surface/kind mount cleanly with 0 cycle diagnostics!
    (let [nil-key-res (html/render
                        [:gui/surface {}]
                        {:surface-contributors {nil {:mode :hiccup :tree [:gui/surface {}]}}})
          nested-mount-res (html/render
                             [:gui/surface {:node-id :outer-chart :surface/kind :chart}
                              [:gui/surface {:node-id :inner-chart :surface/kind :chart}]]
                             {:mounted-slots #{:outer-chart :inner-chart}})
          nh (:html nested-mount-res)]
      (is (string? (:html nil-key-res)))
      (is (not (some #(= :yang.html/recursive-surface-contributor (:code %))
                     (:diagnostics nil-key-res))))
      (is (empty? (:diagnostics nested-mount-res)))
      (is (re-find #"<div [^>]*data-dao-slot=\"k:outer-chart\"[^>]*data-dao-surface-mounted=\"true\"" nh))
      (is (re-find #"<div [^>]*data-dao-slot=\"k:inner-chart\"[^>]*data-dao-surface-mounted=\"true\"" nh)))))
