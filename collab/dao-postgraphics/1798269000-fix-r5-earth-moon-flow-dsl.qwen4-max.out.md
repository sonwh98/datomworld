All verification complete. Here is the handback.

## Verification limit (first)

`run_shell_command`/`monitor` remain turned off in this session — **no tests were executed** (per project no-shell discipline, no shell-less subagent delegation). Verified instead by full re-reads, anchored-regex paren counts with negative controls, and reference/precedence sweeps. One defect was caught and fixed during self-review: a mistyped `(is (some? ex) …)` in the new busy-test (unbound symbol) → corrected to `@busy-ex*` before final verification. Confirm with:

```sh
clojure -M:test -n datomworld.demo.earth-moon-host-test
clojure -M:test -n datomworld.demo.earth-moon-host-test \
  -v datomworld.demo.earth-moon-host-test/r4-handoff-busy-guard-and-cursor-holder-validation
```

## Changes — `src/cljc/datomworld/demo/earth_moon_host.cljc` (1664 → 1689 lines)

**P1 — busy-guard against handoff inside `interpret!`:**
- New `:in-interpret?* (atom false)` on both `:yin-vm` constructors: `attach-vm-connection` merge (line 603) and `open-connection` host merge (line 661).
- `pump!` (lines 841, 856–864): destructures `in-interpret?*`; the `interpret!` call is now `(try (reset! in-interpret?* true) (interpret! host req) (catch …) (finally (reset! in-interpret?* false)))` — flag clears even when `interpret!` throws.
- `attach-vm-connection` early checks (lines 577–579): after the retired check, `(when (some-> (:in-interpret?* pred) deref) (throw … {:reason :predecessor-busy}))` — **before** cursor validation, boot, and retirement. Handoff from `:on-reply` still works because the flag is already cleared when the reply settles (R3 regression unaffected).
- Docstrings updated (attach ~540–549, `pump!` 838–839).

**P2 — non-resettable cursor holders rejected:**
- New `resettable-cursor-holder?` (lines 150–156): `#?(:cljd (instance? cljd.core/Atom holder) :clj (instance? clojure.lang.IAtom holder) :cljs (instance? cljs.core/Atom holder))` — `:cljd` first (load-bearing per `.cljstyle` note); JVM/CLJS branches mirror the existing convention in `ringbuffer.cljc:189–192`.
- `validate-request-cursor!` (lines 159–171): holder check first (line 163–165), throwing `{:reason :invalid-request-cursor}` **before deref** (a `delay` is never realized), then the existing non-advancing probe. Chose explicit rejection over receiver-owned re-wrapping, per the brief's simplest option.

## Tests — `test/datomworld/demo/earth_moon_host_test.cljc` (2061 → 2147 lines)

New JVM-only `deftest r4-handoff-busy-guard-and-cursor-holder-validation` (lines 1495–1578), inserted after the R3 deftest:
1. **R4 P1** (1510–1547): handoff attempted from inside `h`'s `interpret!` on `:earth-moon/open` — asserts flag true during dispatch, throw `{:reason :predecessor-busy}`, `h` unretired, flag cleared after return, open reply settled on `h` (`:ready`, empty pending, reply id 1), and next `tick!` presents normally.
2. **R4 P2** (1548–1578): `delay` holding a valid newest requests cursor → `{:reason :invalid-request-cursor}` at attach, predecessor unretired and fully operational.

## Static verification results

| Check | Result |
|---|---|
| `finally` closer `false\){3}\]$` / `\){4}` | 1 / 0 — exact |
| Busy-throw closer `\){4}$` / `\){5}$` | 1 / 0 — exact |
| Holder-throw closer `\){3}$` / `\){4}$` | 1 / 0 — exact |
| Test final closer `h1\){8}$` / `\){9}$` | 3 (r2/r3/r4) / 0 |
| Test-1 `h` closer (line 1547, 5 parens) + full nesting re-read | PASS |
| `in-interpret?*` sweep (9 hits: 2 constructors, guard, pump!, tests) | consistent |
| Stray `ex` in busy-test scope | none (all 8 `(some? ex)` hits have bound `ex`) |
| `:cljd` before `:clj` in both files | 0 violations |
| Forward refs (`resettable-cursor-holder?` before use), deftest name uniqueness | PASS |
| `.cljstyle` rules (no line-length rule; indentation matches neighbors) | PASS by inspection |

No commits/merges/pushes; `native/jolt-wgpu/` untouched; only the two scope files edited.

**Notes for the next seat:** (1) The `:cljd` branch's `cljd.core/Atom` type name follows the repo's qualified-`cljd.core` convention (`btree.cljc`) but could not be compile-checked here — the Dart lane run will confirm it. (2) The busy flag is intentionally non-reentrant (per the specified design): a nested `pump!` via `reply!` *inside* `interpret!` would clear it in its inner `finally`; the reported direct-handoff reproduction is fully covered.
