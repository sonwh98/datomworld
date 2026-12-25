# Earth/Moon Web and Flutter effect boundary

## Changes

- `src/cljc/datomworld/demo/earth_moon_session.cljc` accepts host texture maps in the two-argument `frame` and a drag action on open. The default frame still uses symbolic textures, and open still defaults to orbit. Stop facts now require the current epoch. The existing Jolt callers provide that epoch.
- `src/cljs/datomworld/demo/earth_moon.cljs` and `src/cljd/datomworld/demo/earth_moon.cljd` use fresh capacity-64 request and fact streams per start and feed a capacity-4 frame stream for the renderer. Native callbacks publish facts, and render requests return a presentation reply after enqueuing a frame. Both hosts open in scrub mode and use the existing ring shading helper. The Web Pause and Reset buttons submit keyboard packets, and the Pause label follows the drained session state.
- `test/datomworld/demo/earth_moon_session_test.cljc` covers the open defaults, host texture sources, pending asset reads, reply matching, and stale stop facts. The JVM-only source assertion is inside the test definition so Dart can discover the test.

## Lifecycle and edge cases

- A resize advances the epoch and reissues pending asset reads. Each host first resolves those requests as superseded in the outgoing epoch. This bounds pending state during repeated resizes and gives active loads a request in the new epoch. Late callbacks check the phase, request ID, and epoch before touching textures or publishing a fact.
- Close releases the timer and input runtime, plus Web listeners and its resize observer. The close reply drains before the host closes the request and fact streams. A restart opens fresh request and fact streams.
- Web keeps canvas-local coordinates in CSS pixels and Flutter keeps pointer coordinates in logical pixels. Both report the corresponding viewport with a scale of 1.0 to the shared input runtime.

## Verification

The focused Shadow build preloads the Web host and runs only the Earth/Moon session tests. The first attempt needed the installed React dependencies, which were copied from the local checkout into the worktree's ignored `node_modules`.

Flutter checks used the pinned SDK and cached packages in writable temporary directories. A temporary Flutter wrapper used offline package resolution and skipped package updates during test execution. The sandboxed test compiled but failed when Flutter tried to bind `127.0.0.1`. The retry with local loopback access passed. The Dart demo compiled through the same compiler as `bb build:demo-cljd`. Its ANTLR generation prerequisite could not resolve the download host, so the compile used local generated Dart recognizers from a checkout with identical Python3 generator inputs. The Dart analyzer reports the existing Flutter Material import deprecation.

### Formatting

```sh
cljstyle check src/cljc/datomworld/demo/earth_moon_session.cljc src/cljs/datomworld/demo/earth_moon.cljs src/cljd/datomworld/demo/earth_moon.cljd test/datomworld/demo/earth_moon_session_test.cljc
```

Exit 0. No output.

### Lint

```sh
clj -M:kondo --lint src/cljc/datomworld/demo/earth_moon_session.cljc src/cljs/datomworld/demo/earth_moon.cljs src/cljd/datomworld/demo/earth_moon.cljd test/datomworld/demo/earth_moon_session_test.cljc
```

Exit 0.

```text
Loading initial Timbre config from: :default
linting took 611ms, errors: 0, warnings: 0
```

### Clojure tests

```sh
clj -M:test -n datomworld.demo.earth-moon-session-test -n datomworld.demo.earth-moon-input-test -n datomworld.demo.earth-moon-scene-test -n datomworld.demo.earth-moon-mac-test
```

Exit 0.

```text
DEPRECATED: Libs must be qualified, change codox => codox/codox (/Users/sto/.gitlibs/libs/latte-kernel/latte-kernel/86fca0d1d054af005cb37395eae04500d45e6279/deps.edn)
DEPRECATED: Libs must be qualified, change codox => codox/codox (/Users/sto/.gitlibs/libs/latte-kernel/latte-kernel/86fca0d1d054af005cb37395eae04500d45e6279/deps.edn)
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing datomworld.demo.earth-moon-input-test

Testing datomworld.demo.earth-moon-mac-test

Testing datomworld.demo.earth-moon-scene-test

Testing datomworld.demo.earth-moon-session-test

Ran 32 tests containing 294 assertions.
0 failures, 0 errors.
```

### Focused ClojureScript compile and tests

```sh
clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^datomworld[.]demo[.]earth-moon-session-test$", :devtools {:preloads [datomworld.demo.earth-moon]}, :output-to "target/earth-moon-boundary-tests.js"}'
```

Exit 0.

```text
Loading initial Timbre config from: :default
[:test] Compiling ...
========= Running Tests =======================

Testing datomworld.demo.earth-moon-session-test

Ran 11 tests containing 104 assertions.
0 failures, 0 errors.
===============================================
[:test] Build completed. (129 files, 128 compiled, 0 warnings, 8.80s)
```

### Focused ClojureDart tests

```sh
env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-session-test
```

Exit 0.

```text
Loading initial Timbre config from: :default
SLF4J(W): No SLF4J providers were found.
SLF4J(W): Defaulting to no-operation (NOP) logger implementation
SLF4J(W): See https://www.slf4j.org/codes.html#noProviders for further details.
SLF4J(W): Class path contains SLF4J bindings targeting slf4j-api versions 1.7.x or earlier.
SLF4J(W): Ignoring binding found at [jar:file:/Users/sto/.m2/repository/org/slf4j/slf4j-simple/1.7.36/slf4j-simple-1.7.36.jar!/org/slf4j/impl/StaticLoggerBinder.class]
SLF4J(W): See https://www.slf4j.org/codes.html#ignoredBindings for an explanation.
Resolving dependencies...
Downloading packages...
+ _fe_analyzer_shared 67.0.0 (112.0.0 available)
+ analyzer 6.4.1 (14.8.0 available)
+ async 2.13.1
+ collection 1.19.1
+ convert 3.1.2
+ crypto 3.0.8
+ file 7.0.1
+ glob 2.2.0
+ meta 1.19.0
+ package_config 2.2.0 (3.0.0 available)
+ path 1.9.1
+ pub_semver 2.2.1
+ source_span 1.10.2
+ string_scanner 1.4.1
+ term_glyph 1.2.2
+ typed_data 1.4.0
+ watcher 1.2.1
+ yaml 3.1.4
Changed 18 dependencies!
3 packages have newer versions incompatible with dependency constraints.
Try `flutter pub outdated` for more information.
Warning: Packages added when offline may not resolve to the latest compatible version available.

=== Compiling cljd.core to Dart 3 ===

=== Compiling to Dart... === @00:13:55
  datomworld.demo.earth-moon-session-test
DYNAMIC WARNING: can't resolve member runes on target type dynamic of library dart:core  at line: 38, column: 46, file: dao/gui/event/text.cljc
DYNAMIC WARNING: can't resolve member length on target type dynamic of library dart:core  at line: 38, column: 36, file: dao/gui/event/text.cljc
Compilation succeeded - I like when a plan comes together! 👨‍🦳 @00:13:58
Running 1 test files in 1 shards
00:00 +0: loading /Users/sto/workspace/datomworld-earth-moon-effects/build/cljd-agg/shard_0_test.dart
00:00 +0: null datomworld.demo.earth-moon-session-test/offscreen-trace
00:00 +1: null datomworld.demo.earth-moon-session-test/open-drag-action
00:00 +2: null datomworld.demo.earth-moon-session-test/mobile-suspend-and-resume
00:00 +3: null datomworld.demo.earth-moon-session-test/asset-replies
00:00 +4: null datomworld.demo.earth-moon-session-test/window-trace
00:00 +5: null datomworld.demo.earth-moon-session-test/close-rejects-in-flight
00:00 +6: null datomworld.demo.earth-moon-session-test/capture-requires-a-current-offscreen-submission
00:00 +7: null datomworld.demo.earth-moon-session-test/asynchronous-asset-replies
00:00 +8: null datomworld.demo.earth-moon-session-test/frame-with-host-textures
00:00 +9: null datomworld.demo.earth-moon-session-test/platform-independent-source
00:00 +10: null datomworld.demo.earth-moon-session-test/resize-and-retired-epoch
00:00 +11: All tests passed!
```

### ClojureDart demo compile

```sh
env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 clj -M:clojuredart:cljd compile --offline datomworld.demo.earth-moon
```

Exit 0.

```text
Loading initial Timbre config from: :default
SLF4J(W): No SLF4J providers were found.
SLF4J(W): Defaulting to no-operation (NOP) logger implementation
SLF4J(W): See https://www.slf4j.org/codes.html#noProviders for further details.
SLF4J(W): Class path contains SLF4J bindings targeting slf4j-api versions 1.7.x or earlier.
SLF4J(W): Ignoring binding found at [jar:file:/Users/sto/.m2/repository/org/slf4j/slf4j-simple/1.7.36/slf4j-simple-1.7.36.jar!/org/slf4j/impl/StaticLoggerBinder.class]
SLF4J(W): See https://www.slf4j.org/codes.html#ignoredBindings for an explanation.
Flutter is deprecating support for Intel-based Macs. A future version of Flutter will require an Apple Silicon Mac to build applications.
Resolving dependencies...
Downloading packages...
+ _fe_analyzer_shared 67.0.0 (112.0.0 available)
+ analyzer 6.4.1 (14.8.0 available)
+ async 2.13.1
+ collection 1.19.1
+ convert 3.1.2
+ crypto 3.0.8
+ file 7.0.1
+ glob 2.2.0
+ meta 1.19.0
+ package_config 2.2.0 (3.0.0 available)
+ path 1.9.1
+ pub_semver 2.2.1
+ source_span 1.10.2
+ string_scanner 1.4.1
+ term_glyph 1.2.2
+ typed_data 1.4.0
+ watcher 1.2.1
+ yaml 3.1.4
Changed 18 dependencies!
3 packages have newer versions incompatible with dependency constraints.
Try `flutter pub outdated` for more information.
Warning: Packages added when offline may not resolve to the latest compatible version available.
Offline mode: No pub dependencies will be updated
Flutter is deprecating support for Intel-based Macs. A future version of Flutter will require an Apple Silicon Mac to build applications.

=== Compiling cljd.core to Dart 3 ===

=== Compiling to Dart... === @00:13:14
  datomworld.demo.earth-moon
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  (no source location)
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  (no source location)
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  (no source location)
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  at line: 54, column: 1, file: dao/postgraphics/path.cljc
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  at line: 55, column: 1, file: dao/postgraphics/path.cljc
🤔 INFO: Useless ^:const, please remove or use ^{:const :required} to assert.  at line: 56, column: 1, file: dao/postgraphics/path.cljc
DYNAMIC WARNING: can't resolve member []= on target type dynamic of library dart:core  (no source location)
DYNAMIC WARNING: can't resolve member runes on target type dynamic of library dart:core  at line: 38, column: 46, file: dao/gui/event/text.cljc
DYNAMIC WARNING: can't resolve member length on target type dynamic of library dart:core  at line: 38, column: 36, file: dao/gui/event/text.cljc
Compilation succeeded - I like when a plan comes together! 👨‍🦳 @00:13:25
```

### Generated Dart analysis

```sh
env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 dart --suppress-analytics analyze --no-fatal-warnings lib/cljd-out/datomworld/demo/earth-moon.dart
```

Exit 0.

```text
Analyzing earth-moon.dart...

   info - earth-moon.dart:17:1 - 'package:flutter/material.dart' is deprecated and shouldn't be used. Use package:material_ui/material_ui.dart instead. See the migration guide at: https://docs.flutter.dev/release/breaking-changes/material-ui-and-cupertino-ui. This feature was deprecated after v3.47.0-0.0.pre. Try replacing the use of the deprecated member with the replacement. - deprecated_member_use

1 issue found.
```

`git diff --check` exited 0 with no output.
