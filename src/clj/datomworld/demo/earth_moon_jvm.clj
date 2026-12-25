(ns datomworld.demo.earth-moon-jvm
  "JVM Clojure Earth/Moon demo over dao.nao.wgpu.native (automatic Java FFM on
   JDK 22+ with JNA fallback on JDK 17+; override via DAO_NAO_WGPU_JVM_FFI or
   -Ddao.nao.wgpu.jvm.ffi=ffm|jna) with offscreen wgpu readback, capture-oracle
   (headless, zero java.desktop dependency), and lazily loaded Swing blit
   (windowed)."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.native :as native]
            [dao.postgraphics.raster :as raster]
            [datomworld.demo.earth-moon-host :as host]
            [datomworld.demo.earth-moon-input :as input]
            [datomworld.demo.earth-moon-scene :as scene]
            [datomworld.demo.earth-moon-session :as session])
  (:import (java.io File)
           (java.nio.file Files)))


(def ^:private asset-files
  {:earth "build/assets/earth_1024.rgba"
   :moon "build/assets/moon_512.rgba"})


(def ^:private ring-tex-width 4)
(def ^:private ring-tex-height 256)


(defn parse-args
  "Parse CLI arguments for the JVM Earth/Moon demo."
  [args]
  (loop [xs (seq args)
         opts {:headless? false
               :frames nil
               :auto-close? false
               :drag-action :orbit
               :output-dir nil
               :yin-vm? false}]
    (if-not xs
      (do
        (when (and (:frames opts) (not (pos? (:frames opts))))
          (throw (ex-info "--frames must be positive" {:frames (:frames opts)})))
        opts)
      (let [[flag & more] xs]
        (case flag
          "--headless" (recur (seq more) (assoc opts :headless? true))
          "--auto-close" (recur (seq more) (assoc opts :auto-close? true))
          "--yin-vm" (recur (seq more) (assoc opts :yin-vm? true))
          "--orbit" (recur (seq more) (assoc opts :drag-action :orbit))
          "--scrub" (recur (seq more) (assoc opts :drag-action :scrub))
          "--frames"
          (if-let [v (first more)]
            (let [n (try
                      (Long/parseLong v)
                      (catch NumberFormatException _
                        (throw (ex-info "Invalid --frames value" {:value v}))))]
              (recur (seq (rest more)) (assoc opts :frames n)))
            (throw (ex-info "--frames requires an integer argument" {})))
          "--output-dir"
          (if-let [v (first more)]
            (recur (seq (rest more)) (assoc opts :output-dir v))
            (throw (ex-info "--output-dir requires a directory path" {})))
          (throw (ex-info (str "Unknown argument: " flag) {:arg flag})))))))


(defn rgba->argb-ints
  "Pack tight top-first RGBA8 bytes into endianness-independent 0xAARRGGBB ints."
  ^ints [^bytes px width height]
  (let [n (* (int width) (int height))
        ints (int-array n)]
    (dotimes [i n]
      (let [o (* 4 i)
            r (bytes/get px o)
            g (bytes/get px (+ o 1))
            b (bytes/get px (+ o 2))
            a (bytes/get px (+ o 3))]
        (aset ints i (unchecked-int
                       (bit-or (bit-shift-left a 24)
                               (bit-shift-left r 16)
                               (bit-shift-left g 8)
                               b)))))
    ints))


(defn ring-texture-bytes
  "Generate deterministic procedural ring RGBA8 bytes of size width * height * 4."
  ^bytes [width height]
  (let [w (int width)
        h (int height)
        out (bytes/alloc (* w h 4))
        denom (double (max 1 (dec h)))]
    (dotimes [y h]
      (let [v (/ (double y) denom)
            b (scene/ring-darkness v)
            r (int (* 255.0 0.92 b))
            g (int (* 255.0 0.84 b))
            blue (int (* 255.0 0.66 b))]
        (dotimes [x w]
          (let [offset (* (+ (* y w) x) 4)]
            (bytes/set! out offset r)
            (bytes/set! out (+ offset 1) g)
            (bytes/set! out (+ offset 2) blue)
            (bytes/set! out (+ offset 3) 255)))))
    out))


(defn metrics
  "Construct clamped positive surface metrics."
  [width height]
  {:pixel-width (max 1 (int width))
   :pixel-height (max 1 (int height))
   :dpi-scale 1.0})


(defn- clamped-window-metrics
  [m]
  (-> m
      (update :pixel-width #(max 1 (min 1024 (int %))))
      (update :pixel-height #(max 1 (min 1024 (int %))))))


(defn- open-device!
  [gpu*]
  (when-not (native/available?)
    (throw (ex-info "Native WGPU library unavailable (run bb build:jolt-wgpu or set JOLT_WGPU_LIBRARY)" {})))
  (host/open-offscreen-device! gpu* {:sleep-fn #(Thread/sleep 0 250000)}))


(defn- read-asset!
  [{:keys [asset]}]
  (if (= asset :ring)
    {:status :bytes :data (ring-texture-bytes ring-tex-width ring-tex-height)}
    (let [path (get asset-files asset)
          f (when path (File. ^String path))]
      (if (and f (.isFile f))
        {:status :bytes :data (Files/readAllBytes (.toPath f))}
        {:status :missing}))))


(defn- deferred-render-failure!
  [{:keys [on-render-failure throw-on-failure?] :as h} origin reply]
  (when on-render-failure
    (on-render-failure h (:req origin) reply))
  (when throw-on-failure?
    (throw (ex-info (or (:message reply) "Earth/Moon host operation failed")
                    {:operation :earth-moon/render :id (:id (:req origin))}
                    (:error reply)))))


(defn- interpret!
  [{:keys [gpu* textures* last-gpu-state* on-pixels!] :as h}
   {:keys [op mode logical-size metrics] :as req}]
  (case op
    :earth-moon/open
    (do
      (open-device! gpu*)
      {:status :ready
       :metrics (or metrics
                    {:pixel-width (first logical-size)
                     :pixel-height (second logical-size)
                     :dpi-scale 1.0})})

    :earth-moon/read-asset
    (read-asset! req)

    :earth-moon/render
    (if (= mode :offscreen)
      (host/render-offscreen! @gpu* req (or (:textures req) @textures*))
      (let [state (host/session-state h)]
        (host/render-window! @gpu* req
                             {:target-metrics (clamped-window-metrics (:metrics state))
                              :current-epoch (or (:epoch state) 0)
                              :textures @textures*
                              :on-pixels! (or on-pixels! (fn [_ _ _ _] nil))
                              :settle! (fn [origin reply]
                                         (host/reply! h (:req origin) reply))
                              :on-render-failure (fn [origin reply]
                                                   (deferred-render-failure! h origin reply))})))

    :earth-moon/capture
    (let [res (host/capture-offscreen! @gpu* req)]
      (when-let [gpu @gpu*]
        (reset! last-gpu-state* @(:state gpu)))
      res)

    :earth-moon/close
    (let [_ (when-let [gpu @gpu*]
              (reset! last-gpu-state* @(:state gpu)))
          close-res (try
                      (if (host/yin-vm? h)
                        (when-let [close-in (some-> (:vm* h) deref :close-input!)]
                          (close-in))
                        (session/close-input! (host/session-state h)))
                      (host/close-device! gpu*)
                      (catch Throwable t
                        (let [dev-res (host/close-device! gpu*)]
                          (if (:ok? dev-res)
                            {:ok? false :error t}
                            dev-res))))]
      (if (:ok? close-res)
        {:status :closed}
        {:status :failed
         :message (or (some-> (:error close-res) ex-message)
                      (str (:error close-res))
                      "Native GPU device close failed")
         :error (:error close-res)
         :result (:result close-res)}))))


(defn make-host
  "Create a JVM Earth/Moon Boundary 1 host connection backed by earth_moon_host.
   Pass {:driver :yin-vm :vm-config {...}} to run the session inside yin.vm."
  ([] (make-host {}))
  ([opts]
   (let [asset-replies* (atom {})
         textures* (or (:textures* opts) (atom {}))
         capture* (or (:capture* opts) (atom nil))
         last-gpu-state* (or (:last-gpu-state* opts) (atom nil))]
     (host/open-connection
       (merge {:gpu* (atom nil)
               :textures* textures*
               :asset-replies* asset-replies*
               :capture* capture*
               :last-gpu-state* last-gpu-state*
               :throw-on-failure? true
               :interpret! interpret!
               :on-reply (fn [_h req reply]
                           (when (and (= :earth-moon/read-asset (:op req))
                                      (contains? #{:earth :moon} (:asset req)))
                             (let [replies (swap! asset-replies* assoc (:asset req) reply)]
                               (when (and (contains? replies :earth)
                                          (contains? replies :moon))
                                 ;; Runs after the reply settled into yin.vm; a
                                 ;; validation failure propagates without stranding
                                 ;; the asset request and leaves no partial cache.
                                 (try
                                   (reset! textures* (session/textures replies))
                                   (catch Exception e
                                     (reset! textures* {})
                                     (throw e))))))
                           (when (= :earth-moon/capture (:op req))
                             (reset! capture* reply)))}
              opts)))))


(defn load-assets!
  "Load Earth and Moon RGBA8 assets (or return empty map for procedural fallback)."
  [{:keys [textures*] :as h}]
  (let [replies (into {} (map (fn [asset]
                                [asset (host/exchange! h :earth-moon/read-asset {:asset asset})])
                              [:earth :moon]))
        loaded (session/textures replies)]
    (reset! textures* loaded)
    loaded))


(defn advance-window-pending!
  "Advance any in-flight windowed GPU pass/readback."
  [{:keys [gpu* on-pixels!] :as h}]
  (let [state (host/session-state h)
        gpu @gpu*]
    (if (and gpu (host/offscreen-busy? gpu))
      (host/advance-window-pending!
        gpu
        (or (:epoch state) 0)
        (clamped-window-metrics (:metrics state))
        (or on-pixels! (fn [_ _ _ _] nil))
        (fn [origin reply]
          (host/reply! h (:req origin) reply))
        (fn [origin reply]
          (deferred-render-failure! h origin reply)))
      :idle)))


(defn render-window-tick!
  "Advance any in-flight windowed GPU pass/readback, and when idle issue the
   next :earth-moon/render request (for :session drivers)."
  [h]
  (let [state (host/session-state h)]
    (when (and (= :ready (:phase state)) (:available? state) (not (:stop? state)))
      (let [pending-status (advance-window-pending! h)]
        (when (and (not (host/yin-vm? h))
                   (or (= :idle pending-status)
                       (= :completed pending-status)))
          (let [fresh (host/session-state h)]
            (when (and (= :ready (:phase fresh)) (:available? fresh) (not (:stop? fresh)))
              (host/exchange! h :earth-moon/render {:frame (session/frame fresh)}))))))))


(defn- dump-frame!
  [path pixels width height]
  (spit path (str "P3\n" width " " height "\n255\n"
                  (str/join " " (for [i (range (* width height)) c (range 3)]
                                  (bytes/get pixels (+ (* i 4) c))))
                  "\n")))


(defn- dump-oracle!
  [path lowered width height]
  (let [pixels (bytes/alloc (* width height 4))
        depth (atom {})
        sink {:viewport-w width
              :viewport-h height
              :depth-get (fn [x y] (get @depth [x y] 1.0))
              :depth-set! (fn [x y z] (swap! depth assoc [x y] z))
              :put-pixel! (fn [x y r g b a]
                            (doseq [[c v] (map-indexed vector [r g b a])]
                              (bytes/set! pixels (+ (* 4 (+ x (* y width))) c)
                                          (int (* 255 (max 0 (min 1 v)))))))}]
    (doseq [pass (:passes lowered)]
      (when (= :clear (get-in pass [:color :load]))
        (let [[r g b a] (get-in pass [:color :clear-value])]
          (doseq [y (range height) x (range width)]
            ((:put-pixel! sink) x y r g b a))))
      (when (= :clear (get-in pass [:depth :load]))
        (reset! depth {}))
      (raster/render-3d!
        (update pass :draws
                (fn [draws]
                  (mapv (fn [draw]
                          (update draw :texture
                                  (fn [tex]
                                    (assoc tex :rgba
                                           (mapv #(bytes/get (:data-bytes tex) %)
                                                 (range (bytes/length (:data-bytes tex))))))))
                        draws)))
        sink))
    (dump-frame! path pixels width height)))


(defn run-headless!
  "Run the offscreen headless oracle without touching any Swing or AWT classes.
   Supports both default `:session` and `:yin-vm? true` drivers."
  [{:keys [frames drag-action output-dir yin-vm?]}]
  (let [frame-count (or frames 1)
        start (host/now-ms)
        h (make-host (if yin-vm?
                       {:driver :yin-vm
                        :vm-config {:mode :offscreen
                                    :drag-action drag-action
                                    :logical-size [800 600]
                                    :frames frame-count
                                    :auto-close? true
                                    :capture-oracle? true}}
                       {}))]
    (try
      (if yin-vm?
        (host/pump! h)
        (do
          (host/exchange! h :earth-moon/open {:mode :offscreen
                                              :drag-action drag-action
                                              :logical-size [800 600]})
          (load-assets! h)))
      (when (empty? @(:textures* h))
        (println "procedural textures (assets not converted; run bb assets:earth-moon-rgba)"))
      (dotimes [n frame-count]
        (host/tick! h (* n 16))
        (when-not yin-vm?
          (host/exchange! h :earth-moon/render {:mode :offscreen :textures @(:textures* h)})))
      (let [capture (if yin-vm?
                      (do
                        (host/pump! h)
                        (or @(:capture* h)
                            (throw (ex-info "yin.vm offscreen session did not produce capture"
                                            {:phase (:phase (host/session-state h))}))))
                      (let [state (host/session-state h)
                            render (host/exchange! h :earth-moon/render
                                                   {:frame (session/frame (assoc-in state [:input :playback] input/initial-playback))
                                                    :mode :offscreen
                                                    :textures @(:textures* h)})]
                        (host/exchange! h :earth-moon/capture {:render-id (:id render)})))
            result (session/capture-oracle capture)
            elapsed (- (host/now-ms) start)
            gpu-state (or @(:last-gpu-state* h)
                          (some-> @(:gpu* h) :state deref)
                          {})]
        (when output-dir
          (.mkdirs (File. ^String output-dir))
          (let [gpu-ppm (str output-dir "/earth-moon-gpu-tick0.ppm")
                cpu-ppm (str output-dir "/earth-moon-cpu-tick0.ppm")]
            (dump-frame! gpu-ppm (:pixels capture) (:width capture) (:height capture))
            (dump-oracle! cpu-ppm (:lowered capture) (:width capture) (:height capture))
            (println (str "EARTH_MOON_DUMPS gpu=" gpu-ppm " cpu=" cpu-ppm))))
        (println (str "EARTH_MOON_READBACK tick=0 lit=" (:lit result)
                      " shadow=" (:shadow result)
                      " hemisphere=" (if (:hemisphere result) "PASS" "FAIL")
                      " texture-tint=" (if (:texture-tint result) "PASS" "FAIL")))
        (println (str "EARTH_MOON_JVM frames=" frame-count
                      " elapsed-ms=" elapsed
                      " pixel=" (if (:pass? result) "PASS" "FAIL")
                      " readback=offscreen-identical-scene"
                      " hemisphere=" (if (:hemisphere result) "PASS" "FAIL")
                      " texture-tint=" (if (:texture-tint result) "PASS" "FAIL")
                      " textures=" (:texture-mode gpu-state)
                      (when yin-vm? " driver=yin.vm")))
        (if (:pass? result) 0 1))
      (finally
        (try
          (when-not (host/halted? h)
            (host/exchange! h :earth-moon/close {}))
          (finally
            (host/close-device! (:gpu* h))
            (host/close-connection! h)))))))


(defn -main
  [& args]
  (let [opts (cond-> (parse-args args)
               (host/yin-vm-enabled? args) (assoc :yin-vm? true))
        code (try
               (if (:headless? opts)
                 (run-headless! opts)
                 ((requiring-resolve 'datomworld.demo.earth-moon-jvm-swing/run-windowed!) opts))
               (catch Throwable t
                 (binding [*out* *err*]
                   (println (str "Earth/Moon JVM demo failed: " (or (ex-message t) t))))
                 1))]
    (System/exit code)))
