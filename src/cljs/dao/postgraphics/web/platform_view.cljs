(ns dao.postgraphics.web.platform-view
  "Browser host for v7 axis-aligned foreign iframe surfaces.")


(defn host
  "The base canvas, iframe stacking container and transparent overlay
   share one CSS layout box."
  [^js canvas ^js container ^js over-canvas]
  {:canvas canvas :container container :over-canvas over-canvas
   :views (atom {}) :seq (atom 0)})


(def ^:private default-sandbox
  "Default iframe sandbox flags preventing top-navigation / same-origin escape."
  "allow-scripts allow-forms")


(defn- valid-iframe-src?
  "Admit only explicit http: or https: URLs for embedded iframes."
  [src]
  (when (string? src)
    (try
      (let [base (when (and (exists? js/window) (.-location js/window))
                   (.-href (.-location js/window)))
            ^js url (if (string? base) (js/URL. src base) (js/URL. src))]
        (contains? #{"http:" "https:"} (.-protocol url)))
      (catch :default _ false))))


(defn- set-iframe-attr!
  [^js node prop attr val]
  (if (.-setAttribute node)
    (.setAttribute node attr val)
    (aset node prop val)))


(defn effect!
  "Apply an attachment effect and return its causal outcome, if any.
   Frame bounds own iframe sizing; browser focus stays host-local."
  [{:keys [container views seq]} {:keys [foreign/id attachment/gen
                                         target/kind config] :as request}]
  (let [effect (or (:effect request) (:effect/kind request))
        entry (get @views id)
        outcome (fn [event data]
                  (merge (select-keys request [:foreign/id :attachment/gen :req/id])
                         {:event event :seq (swap! seq inc)} data))]
    (when (and (keyword? effect) (= "foreign-surface" (namespace effect)))
      (cond
        (#{:foreign-surface/input :foreign-surface/ime} effect)
        nil

        (= :foreign-surface/attach effect)
        (cond
          (not (and (= :platform-view kind) container
                    (or (nil? entry) (> gen (:gen entry)))))
          (outcome :foreign-surface/unsupported {:reason :attachment})

          (not (valid-iframe-src? (:src config)))
          (outcome :foreign-surface/unsupported {:reason :config})

          :else
          (let [^js doc (or (.-ownerDocument ^js container)
                            (when (exists? js/document) js/document))
                ^js node (.createElement doc "iframe")
                sandbox (if (string? (:sandbox config)) (:sandbox config) default-sandbox)
                allow (:allow config)]
            (set! (.-src node) (:src config))
            (set! (.-title node) (or (:title config) "Embedded content"))
            (set-iframe-attr! node "sandbox" "sandbox" sandbox)
            (when (string? allow)
              (set-iframe-attr! node "allow" "allow" allow))
            (set! (.-cssText (.-style node))
                  "position:absolute;border:0;display:none;z-index:1")
            (.appendChild container node)
            (when entry (.remove ^js (:node entry)))
            (swap! views assoc id {:gen gen :node node})
            (outcome :foreign-surface/capabilities {:mode :platform-view :features #{}})))

        (or (nil? entry) (not= gen (:gen entry)))
        (outcome :foreign-surface/unsupported {:reason :attachment-generation})

        (= :foreign-surface/detach effect)
        (do (.remove ^js (:node entry))
            (swap! views dissoc id)
            (outcome :foreign-surface/closed {}))

        (= :foreign-surface/focus effect)
        (do (if (:focused? request)
              (.focus ^js (:node entry))
              (.blur ^js (:node entry)))
            nil)

        (= :foreign-surface/resize effect) nil

        :else (outcome :foreign-surface/unsupported {:reason :effect})))))


(defn layout!
  "Position mounted iframes in CSS pixels from resolved framebuffer bounds."
  [{:keys [canvas views]} [width height] bounds]
  (let [^js box (when (and canvas (.-getBoundingClientRect ^js canvas))
                  (.getBoundingClientRect ^js canvas))
        sx (if box (/ (.-width box) (max 1 width)) 1.0)
        sy (if box (/ (.-height box) (max 1 height)) 1.0)
        by-id (into {} (map (juxt :foreign/id :rect)) bounds)]
    (doseq [[id {:keys [node]}] @views]
      (let [^js style (.-style ^js node)
            [x y w h] (get by-id id)]
        (if (and w h (pos? w) (pos? h))
          (do (set! (.-left style) (str (* sx x) "px"))
              (set! (.-top style) (str (* sy y) "px"))
              (set! (.-width style) (str (* sx w) "px"))
              (set! (.-height style) (str (* sy h) "px"))
              (set! (.-display style) "block"))
          (set! (.-display style) "none"))))))


(defn close!
  [{:keys [views]}]
  (doseq [{:keys [node]} (vals @views)] (.remove ^js node))
  (reset! views {}))
