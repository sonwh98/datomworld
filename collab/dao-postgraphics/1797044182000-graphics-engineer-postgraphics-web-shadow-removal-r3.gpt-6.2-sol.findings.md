Completed-GMT: 2026-12-12 02:59:30 GMT  
Completed-Local: 2026-12-12 09:59:30 +0700

The pre-edit search found exactly three `:dummy-depth` references across `src/` and `test/`. With no code populating the slot, I removed all three from [device.cljs](/Users/sto/workspace/wt-postgraphics-web-shadow/src/cljs/dao/postgraphics/web/gpu/device.cljs).

| Line | Removed from |
|---:|---|
| 101 | `release-resources!` texture cleanup list |
| 118 | `lose-device!` cache reset |
| 130 | `empty-caches` initialization |

### Verification

| Check | Result |
|---|---|
| `git diff --check` | Exit 0 |
| `git status --short` | `device.cljs` plus the five files already modified in rounds 1–2 |
| `cljstyle check src/cljs/dao/postgraphics` | Exit 0 |
| `clj -M:kondo --lint src/cljs/dao/postgraphics` | 0 errors, 0 warnings |
| `bb test:sub:cljs dao.postgraphics` | Exit 0. 17 namespaces, 421 tests, 54,490 assertions, 0 failures, 0 errors |
| Headless Chrome on the two browser namespaces | **All Tests Passed**, 55 tests, 349 assertions |

The Node and browser compiler warning counts matched round 2. Babashka printed the same sandbox `sysctl` diagnostic during shutdown after the passing run.

### Final grep results

The combined `dummy-depth` and `:shadow?` grep across `src/` and `test/` returned no matches (exit 1). The browser `shadow` grep returned exactly four matches:

- `web/canvas.cljs:47` and `web/gpu.cljs:43` advertise `:mesh-3d-shadowed false`.
- `web/wgsl.cljs:212` is the comment in the emitted mesh shader.
- `web/wgsl.cljs:596` is the `shadow` field in the emitted glyph shader.

---
Session-ID: codex thread 01a26824-603b-7913-8689-1d7bff0ca309
