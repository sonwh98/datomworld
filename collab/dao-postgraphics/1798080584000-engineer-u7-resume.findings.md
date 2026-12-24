# U7 held at GUI World parity

Aligned base `71b325418` on `feat/u7-retirement`. The Mac guard passed through both transports. The pre-deletion GUI parity gate in v11 §7 failed on an existing rich-text case. Execution stopped and the aligned production and test trees were restored. No retirement sign-off.

## Reproduction on the unchanged compiler

```sh
clj -Sdeps '{:aliases {:gui-probe {:extra-paths ["test"]}}}' -M:gui-probe collab/dao-postgraphics/1798080584000-u7-gui-parity.clj
```

The probe uses the rich-text form and shaper from `dao.gui.interaction-test/lowers-shaped-and-themed-widgets`. It failed both during the trial and after rollback. The input spans spell `A漢`. The flat path emits a coverage glyph quad and a red underline at [10 0 10 1]. The World has one paragraph with one run containing the empty string, default font and size 14. Structural diagnostics are empty. This is a semantic loss even when the World is structurally valid.

In `src/cljc/dao/gui/compiler.cljc`, shaped-text passes resolved spans into the shaper and forwards its glyph runs at line 850. The fixture supplies atlas, mode and quads without repeating the source string. The World emitter at line 2209 reads text from that glyph payload and defaults to the empty string. The existing compiler-world-test shaper includes the source text, masking this case. The GUI contract needs to preserve authored text and resolved spans through shaping, including providers that return only glyph geometry. Check editor and rich-text parity before retiring the flat producer.

## Trial evidence

Built the native libraries, converted RGBA assets, used Chez Jolt 45fe5194b76c25bb94175b9eb3bff122916c82a8 and ran `bb demo:earth-moon-mac --frames 3 --auto-close`. The aligned driver and the trial eight-export batch driver each presented 3 frames with zero skips and real textures. The trial kept scene preparation and the aligned demo-local Yang emission. An initial occluded window required restoring bounded SDL retries in the trial.

```
EARTH_MOON_READBACK tick=0 lit=[28.971046770601337 38.32739420935412 56.84409799554566] shadow=[1.5217391304347827 6.978260869565218 19.934782608695652] hemisphere=PASS texture-tint=PASS
```

The two GPU PPMs passed cmp and both hashed to f761703cde01b2db31555572cac5e7125cb6c7683189cdf458954377aaa46b41. Local ignored build/u7-hold contains aligned.ppm, batch.ppm and trial.patch. The patch applies to the aligned base and is incomplete. It includes experimental driver and Flutter work and a shared mesh fixture substitution. It still needs consumer, lifecycle and dependency migration.

* Jolt batch dispatch passed on Metal. Rust release library tests passed 22 and the capability matrix passed 40 with the shared mesh-manual fixture.
* Requested JVM stage, flow, pipe, seq and SDL events passed 70 tests with 668 assertions.
* Three trial Canvas test namespaces compiled and passed 16 Flutter tests. Offline pub resolution also changed unrelated dependency versions. The lockfile was restored with the trial.
* The restored dependency graph reports the existing dao.stream.flow self-edge. The old dependencies are still reachable. No CLJS compile or full standalone rebuild claimed.
* All 31 deletion paths remain. The audit refuses this state before LOC reporting. Production delta is zero. All retirement work remains uncommitted, including the 28-row rewrite and 15-row test migration closure. The earlier SDL events work is part of the aligned baseline.
