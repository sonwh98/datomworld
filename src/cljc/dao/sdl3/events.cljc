(ns dao.sdl3.events
  "Pure SDL 3.4 event extraction, shared by the native drain and byte gates."
  (:require [dao.postgraphics.binary :as binary]))


;; Audited against release-3.4.0/include/SDL3/SDL_events.h:
;; https://github.com/libsdl-org/SDL/blob/release-3.4.0/include/SDL3/SDL_events.h
;; type @0 (u32), reserved @4, timestamp @8 (u64 nanoseconds).
;; SDL_WindowEvent: windowID @16, data1 @20, data2 @24; there is no
;; SDL2-style window subevent byte. RESIZED = 0x206 (window units),
;; PIXEL_SIZE_CHANGED = 0x207 (physical pixels), DISPLAY_SCALE_CHANGED = 0x214. Focus gained/lost = 0x20e/0x20f,
;; close requested = 0x210, occluded = 0x216; quit = 0x100.
;; SDL_KeyboardEvent: scancode @24, key @28, mod @32, down/repeat @36/37.
;; SDL_MouseMotionEvent: which @20, state @24, x/y @28/32.
;; SDL_MouseButtonEvent: which @20, button/down @24/25, x/y @28/32.
;; SDL_Event's padded union is 128 bytes on the supported 64-bit ABI.


(defn decode-input
  "Decode an owned SDL_Event byte snapshot. Pure extraction; unknown events
   retain their numeric type. Portable key vocabulary lives in the demo.
   Keyboard modifiers always use the in-struct mod field; keymods is the
   host's drain-time fallback for mouse structs, which have no mod field."
  [b metrics keymods buttons]
  (let [kind (binary/read-uint b 0 4)
        base (cond-> {:sdl/type kind :time-us (quot (binary/read-uint b 8 8) 1000) :metrics metrics}
               (<= 514 kind 538)
               (assoc :sdl/window-id (binary/read-uint b 16 4)
                      :sdl/data1 (binary/read-i32 b 20)
                      :sdl/data2 (binary/read-i32 b 24)))
        position (fn []
                   {:x (* (:dpi-scale metrics) (binary/read-f32 b 28))
                    :y (* (:dpi-scale metrics) (binary/read-f32 b 32))})]
    (merge base
           (case kind
             (768 769) {:input/kind :input/keyboard :scancode (binary/read-uint b 24 4)
                        :keycode (binary/read-uint b 28 4) :keymods (binary/read-uint b 32 2)
                        :down? (not (zero? (binary/read-uint b 36 1)))
                        :repeat? (not (zero? (binary/read-uint b 37 1)))}
             1024 (let [state (binary/read-uint b 24 4)]
                    {:input/kind :input/pointer :phase (if (zero? state) :hover :move)
                     :id (binary/read-uint b 20 4) :buttons state :keymods keymods :position (position)})
             (1025 1026) {:input/kind :input/pointer :phase (if (= kind 1025) :down :up)
                          :id (binary/read-uint b 20 4) :button (binary/read-uint b 24 1)
                          :buttons buttons :keymods keymods :position (position)}
             (518 519) {:input/kind :input/resize
                        :width (binary/read-i32 b 20) :height (binary/read-i32 b 24)
                        :size-unit (if (= kind 518) :window :pixel)}
             532 {:input/kind :input/scale-changed}
             526 {:input/kind :input/focus-gained}
             527 {:input/kind :input/focus-lost}
             (256 528) {:input/kind :input/quit}
             {}))))


(defn exit-requested?
  "Window shell exit: only quit/close event types, or an explicit Escape
   key-down. Window payload bytes are never interpreted as a subtype."
  [b]
  (let [kind (binary/read-uint b 0 4)]
    (or (contains? #{256 528} kind)
        (and (= kind 768) (= 41 (binary/read-uint b 24 4))))))
