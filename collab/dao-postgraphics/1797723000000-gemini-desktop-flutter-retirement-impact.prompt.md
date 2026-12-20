# Gemini Desktop brief — Flutter Android GPU retirement: impact survey (web-grounded, cite sources)

Context: a portable GPU rendering system is about to retire its frozen legacy baseline — a v10 ClojureScript GPU path with a Flutter Android consumer — after cross-host parity gates closed (one cljc core; Chrome, Metal, Vulkan, D3D12 via algebraic-effect handlers; §9.5 parity accepted). The retirement's owner decision asks: what actually breaks for Flutter Android when the v10 CLJS GPU path and its texture plane go away? This survey feeds that ratification — it is NOT about the new system's Android support (out of scope for this decision).

Questions — cite Flutter/Dart/Skia documentation, issue trackers, and ecosystem sources (2025–2026):
Q1. What are the documented ways a Flutter Android app consumes a native GPU rendering surface today (Texture external texture plane, PlatformView, FFI-to-native-render + copy)? Which of these depend on a DART/CLJS-side GPU path at all, versus purely native-side rendering?
Q2. If a legacy CLJS-based renderer that fed a Flutter texture plane is deleted and the app falls back to (a) pure Skia/dart:ui rendering or (b) a native (Rust/Kotlin) renderer — what is lost functionally, per Flutter's own docs and known migration case studies? Anything Android-specific (Impeller vs Skia backend differences, surface lifecycles)?
Q3. Impeller status on Android 2025–2026: default? known gaps that would matter if an app moves GPU work off a custom pipeline and back to Impeller?
Q4. Precedent: published case studies of apps removing custom GPU pipelines/texture planes in favor of framework rendering — what broke, what nobody missed?
Q5. VERDICT for a ratification packet: a 3-line statement of what the retirement risks on Android, what it does not, and what evidence the owner should demand before signing.

Output: Q1–Q5 with citations; end with the 3-line ratification statement.
