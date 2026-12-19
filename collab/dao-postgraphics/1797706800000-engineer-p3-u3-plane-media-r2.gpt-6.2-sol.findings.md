Completed-GMT: 2026-12-19 19:12:28 GMT
Completed-Local: 2026-12-20 02:12:28 +0700
Coding-Agent: codex
Model: gpt-6.2-sol

# P3 U3 R2 — NV12 and P010 plane media

The portable command authoring path emits ordinary sampled 2D texture puts with copy-destination usage and explicit row stride. NV12 uses R8Unorm and RG8Unorm. P010 uses R16Uint for both planes, with adjacent Cb and Cr texels in the chroma texture. This preserves the interleaved fixture bytes and their padding. The shared boundary admits the uploads, verifies the provider's physical plane descriptors, and pins both plane backings through a consuming pass. The native FFI seam was outside this unit.

One Yang WGSL source generates the fragment and compute conversion entry points. The verified output is BT.709 SDR in plain RGBA8Unorm with sRGB-encoded RGB. The shader covers limited and full code ranges, center, left and top-left chroma siting, and optional coverage premultiplied in linear light. HDR transfer and gamut conversion are outside the implemented SDR path.

The redispatch prompt is present at the branch base. The referenced round-1 brief was absent from the checkout and reachable Git history.

## Shiva Vulkan

`nvidia-smi` reported `NVIDIA GeForce RTX 4070 SUPER, 580.196.07`. wgpu 29.0.0 selected `NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07` in the isolated worktree on Shiva.

The JVM exporter decoded the EDN descriptors, passed the binary plane bytes through the portable command normalizer, and sliced each frame's CPU oracle. The wgpu probe uploaded the planes, dispatched compute and drew the fragment pass, read back both outputs, and checked every channel. All 13 SDR fixture frames ran through both stages. For the 10 opaque frames, both stages also matched the fixture's external RGB delivery within 1/255 per channel.

| Format and fixture | Frames | Fragment max RGBA (1/255) | Compute max RGBA (1/255) |
| --- | ---: | --- | --- |
| NV12, limited | 4 | 1 / 1 / 1 / 0 | 1 / 1 / 1 / 0 |
| NV12, full | 3 | 1 / 1 / 1 / 0 | 1 / 1 / 1 / 0 |
| NV12, alpha | 3 | 1 / 1 / 1 / 0 | 1 / 1 / 1 / 0 |
| P010, padded | 3 | 1 / 1 / 1 / 0 | 1 / 1 / 1 / 0 |

```text
running 1 test
Adapter: NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07
test sdr_planes_against_cpu_oracle ... ok

test result: ok. 1 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.46s
```

```sh
export PATH="$HOME/.cargo/bin:$PATH"
clojure -M test/dao/postgraphics/p3_plane_probe.clj
WGPU_BACKEND=vulkan cargo test --manifest-path native/jolt-wgpu/Cargo.toml \
  --locked --offline --features test-readback --test p3_plane_media -- --nocapture
```

## Focused verification

| Lane | Suites | Tests passed | Assertions reported | Failures or errors |
| --- | ---: | ---: | ---: | ---: |
| JVM | 5 | 58 | 525 | 0 |
| CLJS on Node | 4 | 57 | 500 | 0 |
| CLJD on Flutter | 4 | 57 | — | 0 |
| Jolt on Chez, pinned `45fe5194` | 4 | 57 | 500 | 0 |

The portable suites were `dao.nao.wgpu.boundary-test`, `dao.nao.wgpu.command-test`, `dao.nao.wgpu.word-test` and `yang.postgraphics.wgpu.media-test`. The JVM count also includes the dependency closure audit, which passed one test and 25 assertions across all four source targets. clj-kondo reported zero errors and warnings on the changed Clojure sources. `git diff --check` and rustfmt checks passed.

The offline fixture validator reported 2,935 checks, with 30 failures confined to the preparation-tool source addresses and revision in the two manifests. An archive of the untouched feature base `8642d688e` reproduced the same 30 failures. The fixture binary, plane and CPU-oracle checks passed.
