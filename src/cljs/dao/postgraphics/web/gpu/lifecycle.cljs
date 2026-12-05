(ns dao.postgraphics.web.gpu.lifecycle
  "v7 lifecycle effects realized on the browser device: persistent render
   targets (v7-1) and imported external textures (v7-4).  Each entry point
   validates a producer request the way dao.postgraphics.wgpu-renderer's
   effect handlers do, mutates the device, and answers the descriptor a host
   stores — or throws the canonical rejection.  Nothing here is stream
   plumbing: dao.postgraphics.web routes effects off a dao.stream handle."
  (:require [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.validation :as v]
            [dao.postgraphics.web.gpu.device :as device]
            [dao.postgraphics.web.gpu.resources :as res]
            [dao.postgraphics.web.pipeline :as pipeline]))


(defn- require-epoch!
  [state-atom device-epoch what]
  (let [s @state-atom]
    (when-not (and (= :ready (:state s)) (= device-epoch (:device-epoch s)))
      (v/reject! :not-ready (str what " requires the active device epoch")))))


(defn create-persistent-target!
  "Realize :wgpu/create-persistent-target and answer the descriptor the host
   stores as the target's persistent state.  A duplicate id, a non-positive
   extent, a 4x :depth target or an unknown format is a validation failure;
   an extent or format the device refuses is -8."
  [canvas {:keys [device-epoch target/id width height format mipmap? sample-count],
           :or {format :rgba8, mipmap? false, sample-count 1}}]
  (let [state-atom (device/canvas-state canvas)]
    (require-epoch! state-atom device-epoch "Persistent target request")
    (when-not (and (keyword? id) (not (#{:default :image/placeholder} id)))
      (v/reject! "Invalid persistent target id"))
    (when (or (get-in @state-atom [:targets [:persistent id]])
              (not (and (integer? width) (pos? width)
                        (integer? height) (pos? height)
                        (boolean? mipmap?)
                        (contains? #{1 4} sample-count)
                        (not (and (= 4 sample-count) (= :depth format))))))
      (v/reject! "Duplicate persistent target or invalid descriptor"))
    (when-not (contains? pipeline/target-formats format)
      (v/reject! "Invalid target format"))
    (let [descriptor {:id id, :width width, :height height, :format format,
                      :mipmap mipmap?, :sample-count sample-count, :persistent? true}
          target (res/allocate-target! (device/context state-atom {} {}) descriptor)]
      (swap! state-atom assoc-in [:targets [:persistent id]] target)
      descriptor)))


(defn destroy-persistent-target!
  "Realize :wgpu/destroy-persistent-target: release the target's textures.
   Safe right after a submit; the producer's frames stop naming it first."
  [canvas {:keys [device-epoch target/id]}]
  (let [state-atom (device/canvas-state canvas)
        key [:persistent id]]
    (require-epoch! state-atom device-epoch "Resource destruction")
    (when-not (get-in @state-atom [:targets key])
      (v/reject! "Unknown persistent target"))
    (doseq [^js texture (distinct (keep (get-in @state-atom [:targets key]) [:color :depth]))]
      (when (and texture (.-destroy texture))
        (.destroy texture)))
    (swap! state-atom update :targets dissoc key)
    nil))


(defn import-external-texture!
  "Realize :wgpu/import-external-texture for a {:local/token} payload: copy
   `source` — an HTMLVideoElement, HTMLCanvasElement, ImageBitmap or
   OffscreenCanvas — under foreign/id.  A later import of the same id needs
   a generation at least as old as the current one; an :animated? source is
   re-copied at every frame that samples it."
  [canvas {:keys [device-epoch foreign/id attachment/gen width height source animated?]}]
  (let [state-atom (device/canvas-state canvas)
        current (get-in @state-atom [:external-textures id])]
    (require-epoch! state-atom device-epoch "External texture request")
    (when-not (and (lower/foreign-id? id) (integer? gen) (pos? gen)
                   (integer? width) (pos? width)
                   (integer? height) (pos? height)
                   (some? source))
      (v/reject! "External texture import requires a logical ID, generation, source and active epoch"))
    (when (and current (< gen (:attachment/gen current)))
      (v/reject! "Obsolete attachment generation"))
    (let [entry (res/import-external! (device/context state-atom {} {}) source width height)]
      (when (and current (.-destroy ^js (:texture current)))
        (.destroy ^js (:texture current)))
      (swap! state-atom assoc-in [:external-textures id]
             (assoc entry
                    :attachment/gen gen, :device-epoch device-epoch,
                    :source source, :animated? (boolean animated?)))
      nil)))
