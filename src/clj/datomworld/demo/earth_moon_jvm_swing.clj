(ns datomworld.demo.earth-moon-jvm-swing
  "Swing windowed shell for the JVM Earth/Moon demo. Loaded lazily by
   datomworld.demo.earth-moon-jvm only in windowed mode so headless runs have
   zero java.desktop / AWT / Swing dependency."
  (:require [datomworld.demo.earth-moon-host :as host]
            [datomworld.demo.earth-moon-input :as input]
            [datomworld.demo.earth-moon-jvm :as jvm]
            [datomworld.demo.earth-moon-scene :as scene])
  (:import (java.awt Color Dimension Graphics)
           (java.awt.event ComponentListener FocusListener KeyEvent KeyListener
                           MouseEvent MouseListener MouseMotionListener WindowListener)
           (java.awt.image BufferedImage)
           (java.util.concurrent ConcurrentLinkedQueue CountDownLatch Executors
                                 ScheduledExecutorService TimeUnit)
           (javax.swing JFrame JPanel SwingUtilities WindowConstants)))


(def ^:private vk->code
  {27 :escape
   32 :space
   37 :arrow-left
   38 :arrow-up
   39 :arrow-right
   40 :arrow-down
   82 :key-r})


(defn swing-key->code
  "Map an AWT KeyEvent VK_* code to a portable earth-moon-input keyword, or nil."
  [vk]
  (get vk->code vk))


(defn swing-mouse-buttons
  "Map an AWT InputEvent/getModifiersEx bitmask to portable primary/secondary/auxiliary bits."
  [modifiers-ex]
  (let [m (long (or modifiers-ex 0))]
    (bit-or (if (pos? (bit-and m 1024)) 1 0)
            (if (pos? (bit-and m 4096)) 2 0)
            (if (pos? (bit-and m 2048)) 4 0))))


(defn- make-argb-image
  [^bytes pixels width height]
  (let [img (BufferedImage. (int width) (int height) BufferedImage/TYPE_INT_ARGB)]
    (.setRGB img 0 0 (int width) (int height)
             (jvm/rgba->argb-ints pixels width height) 0 (int width))
    img))


(defn- enqueue-pointer!
  [^ConcurrentLinkedQueue events* phase ^MouseEvent e]
  (let [buttons (swing-mouse-buttons (.getModifiersEx e))]
    (.add events* {:kind :input
                   :packet {:input/kind :input/pointer
                            :phase phase
                            :id 1
                            :type :mouse
                            :buttons buttons
                            :position {:x (.getX e) :y (.getY e)}
                            :pressure (if (pos? buttons) 1.0 0.0)
                            :time-us (host/now-us)}})))


(defn- enqueue-key!
  [^ConcurrentLinkedQueue events* phase ^KeyEvent e]
  (when-let [code (swing-key->code (.getKeyCode e))]
    (.add events* {:kind :input
                   :packet {:input/kind :input/keyboard
                            :phase phase
                            :code code
                            :logical (input/logical-key (str (.getKeyChar e)))
                            :repeat? false
                            :time-us (host/now-us)}})))


(defn- drain-ui-events!
  [h ^ConcurrentLinkedQueue events*]
  (loop []
    (when-let [evt (.poll events*)]
      (case (:kind evt)
        :input (host/input! h (:packet evt))
        :surface (host/surface! h (jvm/metrics (:width evt) (:height evt))
                                (and (pos? (:width evt)) (pos? (:height evt))))
        :stop (host/stop! h)
        nil)
      (recur))))


(defn run-windowed!
  "Run the interactive Swing window with a dedicated 60 Hz GPU/session worker thread."
  [{:keys [frames auto-close? drag-action]}]
  (let [image* (atom nil)
        ^ConcurrentLinkedQueue events* (ConcurrentLinkedQueue.)
        h (jvm/make-host {:on-pixels! (fn [pixels width height _origin]
                                        (reset! image* (make-argb-image pixels width height)))})
        done (CountDownLatch. 1)
        exit-code* (atom 0)
        ^ScheduledExecutorService executor (Executors/newSingleThreadScheduledExecutor)
        frame* (atom nil)
        panel* (atom nil)
        closed* (atom false)
        shutdown! (fn [code]
                    (when (compare-and-set! closed* false true)
                      (reset! exit-code* code)
                      (.shutdown executor)
                      (try
                        (host/exchange! h :earth-moon/close {})
                        (catch Throwable t
                          (binding [*out* *err*]
                            (println (str "Earth/Moon close error: " (or (ex-message t) t))))
                          (when (zero? @exit-code*)
                            (reset! exit-code* 1))))
                      (SwingUtilities/invokeLater
                        (fn []
                          (when-let [^JFrame f @frame*]
                            (.dispose f))))
                      (.countDown done)))]
    (SwingUtilities/invokeAndWait
      (fn []
        (let [panel (proxy [JPanel] []
                      (paintComponent
                        [^Graphics g]
                        (proxy-super paintComponent g)
                        (when-let [^BufferedImage img @image*]
                          (.drawImage g img 0 0 (.getWidth this) (.getHeight this) nil))))
              frame (JFrame. "Earth and Moon")]
          (.setPreferredSize panel (Dimension. 800 600))
          (.setBackground panel (Color. 6 5 16))
          (.setFocusable panel true)
          (.addMouseListener
            panel
            (reify MouseListener
              (mousePressed
                [_ e]
                (.requestFocusInWindow panel)
                (enqueue-pointer! events* :down e))

              (mouseReleased [_ e] (enqueue-pointer! events* :up e))

              (mouseClicked [_ _] nil)

              (mouseEntered [_ _] nil)

              (mouseExited [_ _] nil)))
          (.addMouseMotionListener
            panel
            (reify MouseMotionListener
              (mouseDragged [_ e] (enqueue-pointer! events* :move e))

              (mouseMoved [_ e] (enqueue-pointer! events* :move e))))
          (.addKeyListener
            panel
            (reify KeyListener
              (keyPressed [_ e] (enqueue-key! events* :down e))

              (keyReleased [_ e] (enqueue-key! events* :up e))

              (keyTyped [_ _] nil)))
          (.addFocusListener
            panel
            (reify FocusListener
              (focusGained
                [_ _]
                (.add events* {:kind :input :packet {:input/kind :input/focus-gained}}))

              (focusLost
                [_ _]
                (.add events* {:kind :input :packet {:input/kind :input/focus-lost}}))))
          (.addComponentListener
            panel
            (reify ComponentListener
              (componentResized
                [_ _]
                (.add events* {:kind :surface
                               :width (.getWidth panel)
                               :height (.getHeight panel)}))

              (componentMoved [_ _] nil)

              (componentShown [_ _] nil)

              (componentHidden [_ _] nil)))
          (.setDefaultCloseOperation frame WindowConstants/DO_NOTHING_ON_CLOSE)
          (.addWindowListener
            frame
            (reify WindowListener
              (windowClosing [_ _] (.add events* {:kind :stop}))

              (windowOpened [_ _] nil)

              (windowClosed [_ _] nil)

              (windowIconified [_ _] nil)

              (windowDeiconified [_ _] nil)

              (windowActivated [_ _] nil)

              (windowDeactivated [_ _] nil)))
          (.setContentPane frame panel)
          (.pack frame)
          (.setLocationRelativeTo frame nil)
          (.setVisible frame true)
          (.requestFocusInWindow panel)
          (reset! panel* panel)
          (reset! frame* frame))))
    (.execute
      executor
      (fn []
        (try
          (host/exchange! h :earth-moon/open {:mode :window
                                              :drag-action drag-action
                                              :metrics (jvm/metrics 800 600)})
          (let [textures (jvm/load-assets! h)]
            (when (empty? textures)
              (println "procedural textures (assets not converted; run bb assets:earth-moon-rgba)")))
          (println (str "EARTH_MOON_READY drag=" (name drag-action)
                        " click/Space=pause Left/Right=reverse/forward Up/Down=speed R=reset Esc=quit"))
          (flush)
          (.scheduleAtFixedRate
            executor
            (fn []
              (try
                (drain-ui-events! h events*)
                (let [state @(:session h)
                      frame-limit-hit? (and frames auto-close?
                                            (>= (:presented-count state) frames))]
                  (if (or (:stop? state) frame-limit-hit?)
                    (shutdown! 0)
                    (do
                      (host/tick! h)
                      (jvm/render-window-tick! h)
                      (SwingUtilities/invokeLater
                        (fn []
                          (when-let [^JPanel p @panel*]
                            (.repaint p)))))))
                (catch Throwable t
                  (binding [*out* *err*]
                    (println (str "Earth/Moon render error: " (or (ex-message t) t))))
                  (shutdown! 1))))
            0
            scene/frame-interval-ms
            TimeUnit/MILLISECONDS)
          (catch Throwable t
            (binding [*out* *err*]
              (println (str "Earth/Moon startup error: " (or (ex-message t) t))))
            (shutdown! 1)))))
    (.await done)
    @exit-code*))
