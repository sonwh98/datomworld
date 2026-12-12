Completed-GMT: 2026-12-12 00:58:58 GMT  
Completed-Local: 2026-12-12 07:58:58 Asia/Ho_Chi_Minh

Applied the Architect’s ruling in [gpu.cljd](/Users/sto/workspace/wt-postgraphics-gpu-fix/src/cljd/dao/postgraphics/flutter/gpu.cljd), the only modified file. I read the findings under timestamp `1797036582000`. The supplied path used `1797036662000`.

`submit-gpu!` renders when state is ready, returns `nil` during initial warm-up, and restores the exact refusal after a recorded failure. Retries coexist with the failure record. `ensure-gpu-ready!` still clears the in-flight future as before and can start another attempt. Frames continue to refuse during that retry until successful installation clears `:failed?`.

### Final code at the changed sites

**State and installation.** The successful installation clears the flag in the same update that publishes the GPU handles. The missing-shader branch sets it.

```clojure
(defonce ^:private gpu-state
  (atom {:context nil,
         :pipeline nil,
         :host-buffer nil,
         :white-texture nil,
         :failed? false}))
```

```clojure
        (swap! gpu-state assoc
               :context ctx
               :pipeline pipeline
               :host-buffer (.createHostBuffer ctx)
               :white-texture white-texture
               :failed? false))
      (do (swap! gpu-state assoc :failed? true)
          (dart/print "GPU shaders not found in bundle.")))))
```

**Remaining failure sites**, in order: no context, nil shader library, and async error.

```clojure
            (do (swap! gpu-state assoc :failed? true)
                (dart/print "Flutter GPU is not available on this device.")
                (async/Future.value false))
```

```clojure
                                     (do (swap! gpu-state assoc :failed? true)
                                         (dart/print
                                           "Failed to load shader library")
                                         false)
```

```clojure
                          (.catchError
                            (fn [e]
                              (reset! gpu-ready-future nil)
                              (swap! gpu-state assoc :failed? true)
                              (dart/print
                                (str "Failed to load GPU shaders: " e))
                              false))
```

**Submission outcomes**, with the render body elided.

```clojure
  (let [state @gpu-state
        ^gpu/GpuContext? context (:context state)
        ^gpu/RenderPipeline? pipeline (:pipeline state)
        ^gpu/HostBuffer? host-buffer (:host-buffer state)]
    (cond
      (and context pipeline host-buffer)
      ;; Existing render body, with the depth allocation below.

      (:failed? state)
      (v/reject! :unsupported-op
                 "Flutter GPU is not available; Canvas fallback is disabled")

      :else nil)))
```

**Depth format.** The SDK declares `defaultDepthStencilFormat` as a Dart getter. The adapter reads it with ClojureDart’s property accessor, `(.-defaultDepthStencilFormat context)`.

```clojure
            depth-format (.-defaultDepthStencilFormat context)
            ^gpu/Texture depth-texture (.createTexture
                                         context
                                         gpu/StorageMode.devicePrivate
                                         (int width)
                                         (int height)
                                         .format
                                         (if (= depth-format
                                                gpu/PixelFormat.unknown)
                                           gpu/PixelFormat.d32FloatS8UInt
                                           depth-format))
```

### Static verification

- `git diff --check` exited `0` with no output.
- `git status --short` printed ` M src/cljd/dao/postgraphics/flutter/gpu.cljd`.
- `cljstyle check` exited `0` with no formatter diagnostics. Mise reported two cache-write permission warnings.
- `clj -M:kondo --lint` exited `2` with zero errors and the same two pre-existing warnings.

```text
src/cljd/dao/postgraphics/flutter/gpu.cljd:283:9: warning: unused binding verts
src/cljd/dao/postgraphics/flutter/gpu.cljd:328:9: warning: unused binding verts
linting took 209ms, errors: 0, warnings: 2
```

---
Session-ID: codex thread 01a267b6-93db-74f1-a5ac-e621d5e872ec
Usage: {"input_tokens": 976334, "cached_input_tokens": 926336, "cache_write_input_tokens": 0, "output_tokens": 5237, "reasoning_output_tokens": 459}
