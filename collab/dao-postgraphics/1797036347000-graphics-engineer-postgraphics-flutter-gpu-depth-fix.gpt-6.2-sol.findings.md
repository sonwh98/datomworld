Completed-GMT: 2026-12-12 00:46:59 GMT  
Completed-Local: 2026-12-12 07:46:59 Asia/Ho_Chi_Minh

Changed only [gpu.cljd](/Users/sto/workspace/wt-postgraphics-gpu-fix/src/cljd/dao/postgraphics/flutter/gpu.cljd). GPU submission now returns `nil` while any required state field is missing, and the depth-stencil texture uses `d32FloatS8UInt`.

### Final code at the changed sites

`create-rgba-texture!` accepts a nil context and still builds the CPU-backed texture.

```clojure
             (let [^gpu/GpuContext? context (:context @gpu-state)
                   gpu-tex (when context
                             (let [^gpu/Texture texture (.createTexture
                                                          context
                                                          gpu/StorageMode.hostVisible
                                                          width
                                                          height)]
                               (.overwrite texture rgba)
                               texture))]
               (tex/->PgTexture gpu-tex rgba-list width height))
```

`submit-gpu!` uses nullable hints and a `when` guard, whose false branch returns `nil`.

```clojure
  (let [state @gpu-state
        ^gpu/GpuContext? context (:context state)
        ^gpu/RenderPipeline? pipeline (:pipeline state)
        ^gpu/HostBuffer? host-buffer (:host-buffer state)]
    (when (and context pipeline host-buffer)
```

```clojure
            ^gpu/Texture depth-texture (.createTexture
                                         context
                                         gpu/StorageMode.devicePrivate
                                         (int width)
                                         (int height)
                                         .format
                                         gpu/PixelFormat.d32FloatS8UInt)
```

The remaining `gpu-state` field reads already use unhinted values. The scan found no additional instances of the nil-cast issue.

No test was added. `submit-gpu!` calls native Flutter GPU initialization before reading state, and the existing tests provide no initialization stub. The Dart lane and macOS harness run remain pending.

### Static verification

- `git diff --check` exited `0` with no output.
- `git status --short` printed ` M src/cljd/dao/postgraphics/flutter/gpu.cljd`.
- `cljstyle check` exited `0` with no formatter diagnostics. Mise reported permission errors writing two cache files.
- `clj -M:kondo --lint` exited `2` with the output below. Linting the `HEAD` version reported the same two warnings.

```text
src/cljd/dao/postgraphics/flutter/gpu.cljd:274:9: warning: unused binding verts
src/cljd/dao/postgraphics/flutter/gpu.cljd:319:9: warning: unused binding verts
linting took 176ms, errors: 0, warnings: 2
```

---
Session-ID: codex thread 01a267b6-93db-74f1-a5ac-e621d5e872ec
Usage: {"input_tokens": 585424, "cached_input_tokens": 543232, "cache_write_input_tokens": 0, "output_tokens": 2956, "reasoning_output_tokens": 294}
