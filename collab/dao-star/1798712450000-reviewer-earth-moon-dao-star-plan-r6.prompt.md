# Codex R6 Final Sign-Off Review: Earth/Moon → Unified `dao.star` v3 Implementation Specification

You are resuming review session `01a2cba7-fa91-7881-8297-4fc50c99a97d` on `/Users/sto/workspace/datomworld` (`master` @ `53246d56961e875308a6df43a10b98c36094c9cc`).

## Task
Verify that the final 2 remaining R5 defects (`M7` and `m4`) are cleanly resolved in:
- `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`

against live repository contracts (`src/` and `test/`, which remain unmodified).

## Targeted R5 → R6 Verification Checklist
1. **M7 (Interactive vs. Headless Commands + JVM Desktop Coverage)**:
   - **Android**: `bb demo:earth-moon-android --tick 0 --frames 1 --auto-close` is retained strictly as the headless offscreen readback oracle (`tools/earth-moon-android/run.sh:83,102–109`); a distinct interactive Android launcher-app command (`tools/earth-moon-launcher-app/build.sh` staging `demo/earth_moon_android.jolt` / `host_shim.c`) is added for `jolt_relay_host_facts`, `jolt_relay_input_poll`, touch input, surface loss/recreation, and live presentation evidence.
   - **JVM**: `bb demo:earth-moon-jvm --headless --frames 1 --auto-close` is retained strictly as the headless offscreen oracle (`earth_moon_jvm.clj:330–331,410–412`); a distinct interactive JVM Swing command (`bb demo:earth-moon-jvm --frames 600 --auto-close`) is added for live Swing presentation and lifecycle, covering **macOS, Linux, and Windows**.
2. **m4 (Gate 17B Qualified Retired Namespace Scan + File-Deletion Check)**:
   - Gate 17B `rg` scan matches qualified retired implementation namespaces (`datomworld\.demo\.earth-moon-(host(-vm)?|vm|batch(-core)?|scene|session|input|mac)\b`) across `src test demo tools` (PASS = exit `1`, FAIL = `0` or `2`), preserving legitimate surviving `demo.earth-moon-mac`, `bb demo:earth-moon-mac`, and `:earth-moon/{earth,moon,ring}` identifiers.
   - Separate file-absence check verifies deletion of the retired legacy source files.

## Output Format
Confirm `M7` and `m4` status (`CLOSED`/`OPEN`) and output:
- `CONFIRM: READY_FOR_IMPLEMENTATION` (if both are closed)
- or `REQUEST_SPEC_REVISIONS` (only if a concrete defect remains).
