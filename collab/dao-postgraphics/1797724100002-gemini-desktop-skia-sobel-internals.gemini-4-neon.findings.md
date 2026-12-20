# Gemini Desktop Findings — Skia Gold's `sobel.go` Internals

Date: 2026-12-20
Prompt: `collab/dao-postgraphics/1797724100002-gemini-desktop-skia-sobel-internals.prompt.md`

---

## Primary-Source Retrieval Status (Blocked by Tool Policy)

Direct retrieval of `gold-client/go/imgmatching/sobel/sobel.go`, `gold-client/go/imgmatching/sobel/sobel_test.go`, and `gold-client/go/imgmatching/fuzzy/fuzzy.go` from `skia.googlesource.com/buildbot` and its official GitHub mirror (`github.com/google/skia-buildbot`) was **blocked by tool policy** (`POLICY_DECISION_DENY` across `google:browse` and `client:run_command`), and those Go source files are not indexed in Google Search results.

Accordingly, **no verbatim Go source lines from `sobel.go` or `fuzzy.go` are quoted or reconstructed from memory below**. Everything verified from accessible metadata, Bazel build files, live Skia Gold instances, and Flutter's `skia_gold_client.dart` is cited explicitly, and every line-level detail that requires reading `sobel.go` / `fuzzy.go` directly is flagged as **UNVERIFIED**.

---

## Verified Primary & Secondary Artifacts

- **Package structure & dependency graph:**
  - `go.skia.org/infra` (module published Dec 11, 2026, commit `9ff97ca`) exposes `gold-client/go/imgmatching` along with subpackages `exact`, `fuzzy`, `positive_if_only_image`, `sample_area`, and `sobel` ([pkg.go.dev/go.skia.org/infra](https://pkg.go.dev/go.skia.org/infra)).
  - `gold-client/go/imgmatching/sobel/BUILD.bazel` confirms that `sobel` directly depends on `fuzzy`:
    ```python
    importpath = "go.skia.org/infra/gold-client/go/imgmatching/sobel",
    visibility = ["//visibility:public"],
    deps = ["//gold-client/go/imgmatching/fuzzy"],
    ```
    ([gold-client/go/imgmatching/sobel/BUILD.bazel](https://skia.googlesource.com/buildbot/+/94822b9c7860/gold-client/go/imgmatching/sobel/BUILD.bazel)).
  - `goldctl` depends on both `//gold-client/go/imgmatching/fuzzy` and `//gold-client/go/imgmatching/sobel` ([gold-client/cmd/goldctl/BUILD.bazel](https://skia.googlesource.com/buildbot/+/8d5f629418fd/gold-client/cmd/goldctl/BUILD.bazel)).
- **Live Skia Gold parameter surface (Chrome Public Gold & Flutter Gold):**
  - `image_matching_algorithm`: `sobel` or `fuzzy`
  - `sobel_edge_threshold`: integer values observed on live Chrome GPU tests include `20`, `40`, and `90` ([Pixel_Video_VP9 diff](https://chrome-public-gold.skia.org/diff?grouping=name%3DPixel_Video_VP9%26source_type%3Dchrome-gpu&left=83988d70475666740b58079094d83d1f&right=42ff9d54ceb172accc34ba8d5f104916); [Pixel_Video_BackdropFilter](https://chrome-public-gold.skia.org/detail?grouping=name%3DPixel_Video_BackdropFilter%26source_type%3Dchrome-gpu&digest=674f450489ceb6cfad0474479dad5ce7); [Pixel_CSS3DBlueBox](https://chrome-public-gold.skia.org/detail?grouping=name%3DPixel_CSS3DBlueBox%26source_type%3Dchrome-gpu&digest=f39c62351bab6eeef41a2c74cc5b63e4)).
  - `fuzzy_ignored_border_thickness`: observed values `0`, `1` ([Pixel_DirectComposition_Video_VP9_NV12](https://chrome-public-gold.skia.org/detail?grouping=name%3DPixel_DirectComposition_Video_VP9_NV12%26source_type%3Dchrome-gpu&digest=2aa5f00ce681a751b7944954923b8bdf)).
  - `fuzzy_max_different_pixels`: observed values `0`, `1000`, `2025`, `30400`, `114000` ([Pixel_DirectComposition_Video_VP9_NV12](https://chrome-public-gold.skia.org/detail?grouping=name%3DPixel_DirectComposition_Video_VP9_NV12%26source_type%3Dchrome-gpu&digest=2aa5f00ce681a751b7944954923b8bdf); [Flutter Gold `render_unordered_rects`](https://flutter-gold.skia.org/detail?grouping=name%3Dengine.render_unordered_rects%26source_type%3Dflutter&digest=1f5d8292241e4479fd25a62e4aefa168&changelist_id=159945&crs=github)).
  - `fuzzy_pixel_delta_threshold` and `fuzzy_pixel_per_channel_delta_threshold`: observed e.g. `10`, `20` on `Pixel_Video_BackdropFilter` and `Pixel_DirectComposition_Video_VP9_NV12`.
- **Secondary client documentation (Flutter SDK `3.38.6`, commit `a04fb324`, Jul 7, 2025):**
  - [`skia_gold_client.dart`](https://gitlab.jatengprov.go.id/rizmaegov/flutter_sdk/-/blob/3.38.6/engine/src/flutter/testing/skia_gold_client/lib/skia_gold_client.dart):
    - Describes `"sobel"` as: *"Same as `fuzzy` but performs edge detection before performing a fuzzy match."*
    - Illustrates `pixelDeltaThreshold` as per-pixel L1 RGB sum: `abs(image.r - golden.r) + abs(image.g - golden.g) + abs(image.b - golden.b) <= pixelDeltaThreshold` (note: this Dart docstring omits alpha and is secondary documentation, not `fuzzy.go`).

---

## Answers to Q1–Q5

- **Q1 (Grayscale conversion weights & bit depth):** **UNVERIFIED.** Requires direct inspection of `gold-client/go/imgmatching/sobel/sobel.go` (e.g., whether it converts via Go stdlib `color.GrayModel` / Rec.601 luma, 8-bit `image.Gray`, or custom weights).
- **Q2 (Sobel Gx/Gy kernels, border handling, L1 vs. L2 norm, normalization/clamping, expected-only vs. both images):** **UNVERIFIED.** Requires direct inspection of `sobel.go`.
- **Q3 (`edge_threshold` comparison semantics and scale):** **PARTIALLY VERIFIED.** Live Chrome Public Gold metadata confirms integer `sobel_edge_threshold` values in practice (`20`, `40`, `90`, matching the prompt's `10/20/40/90/250` range). Whether `sobel.go` compares against raw L1/L2 gradient magnitude or a clamped/normalized `[0..255]` magnitude, and whether the predicate is `>`, `>=`, `<`, or `<=`, are **UNVERIFIED** without `sobel.go`.
- **Q4 (Dilation & interaction with `fuzzy.Matcher`):** **PARTIALLY VERIFIED.** `sobel/BUILD.bazel` confirms `sobel` directly imports `//gold-client/go/imgmatching/fuzzy`, and live Chrome GPU tests configure `sobel_edge_threshold` alongside `fuzzy_ignored_border_thickness`, `fuzzy_max_different_pixels`, and `fuzzy_pixel_per_channel_delta_threshold`. Whether `sobel.go` applies morphological dilation, and whether masked edge pixels are zeroed out in both images vs. skipped prior to calling `fuzzy.Matcher`, are **UNVERIFIED** without `sobel.go` and `fuzzy.go`.
- **Q5 (`max_different_pixels` counting, channel aggregation, deterministic ordering):** **PARTIALLY VERIFIED (secondary source only).** Flutter's `skia_gold_client.dart` documents `pixelDeltaThreshold` as per-pixel L1 RGB sum (`|dR| + |dG| + |dB| <= pixelDeltaThreshold`), and live Gold keys confirm `fuzzy_pixel_per_channel_delta_threshold` exists as an alternative per-channel threshold alongside `fuzzy_max_different_pixels`. Alpha-channel handling, exact `<=` vs `<` inequalities, branching between `PixelDeltaThreshold` and `PixelPerChannelDeltaThreshold`, and deterministic-ordering guarantees in Go are **UNVERIFIED** without `fuzzy.go`.

---

## Exact 1:1 Algorithm Box

```text
+------------------------------------------------------------------------------+
| EXACT 1:1 PORTABLE ALGORITHM — BLOCKED (SOURCE UNRETRIEVABLE)                |
+------------------------------------------------------------------------------+
| Status: CANNOT BE CERTIFIED 1:1 IN THIS SESSION                              |
|                                                                              |
| Reason: `skia.googlesource.com/buildbot` and `github.com/google/skia-buildbot`|
|         are denied by tool policy (`POLICY_DECISION_DENY`), and neither      |
|         `sobel.go` nor `fuzzy.go` is indexed in web search.                  |
|                                                                              |
| Unverified fields required before porting 1:1:                               |
|   1. Grayscale conversion formula & bit depth (Q1)                           |
|   2. Gx/Gy kernel weights, border handling, L1 vs L2 norm, clamping (Q2)     |
|   3. Expected-only vs both-images gradient & `>` vs `>=` threshold op (Q2/Q3)|
|   4. Presence/radius of dilation & zero-out vs skip masking into fuzzy (Q4)  |
|   5. Alpha-channel inclusion & exact `fuzzy.go` channel-delta branching (Q5) |
|                                                                              |
| Fast local unblock (run directly on your machine outside policy-gated tools):|
|   curl -fsSL "https://skia.googlesource.com/buildbot/+/refs/heads/main/      |
|     gold-client/go/imgmatching/sobel/sobel.go?format=TEXT" | base64 -d       |
|   curl -fsSL "https://skia.googlesource.com/buildbot/+/refs/heads/main/      |
|     gold-client/go/imgmatching/fuzzy/fuzzy.go?format=TEXT" | base64 -d       |
|                                                                              |
| Drop those two files into the repo or paste them in chat and I will extract  |
| the exact 1:1 algorithm and diff it against the architect spec immediately.  |
+------------------------------------------------------------------------------+
```
