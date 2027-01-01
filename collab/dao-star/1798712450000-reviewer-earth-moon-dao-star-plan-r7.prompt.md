# Codex R7 Final Sign-Off Review: Earth/Moon → Unified `dao.star` v3 Implementation Specification

You are resuming review session `01a2cba7-fa91-7881-8297-4fc50c99a97d` on `/Users/sto/workspace/datomworld` (`master` @ `53246d56961e875308a6df43a10b98c36094c9cc`).

## Task
Verify that both R6 micro-corrections (`M7` and `m4`) are cleanly applied in:
- `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`

1. **M7**: Interactive Android launcher command is `bash tools/earth-moon-launcher-app/build.sh run` in §5 (Slice 4), §8.1, and §9 (with `bb demo:earth-moon-android --tick 0 --frames 1 --auto-close` scoped strictly as the headless oracle).
2. **m4**: Gate 17B qualified retired-namespace regex includes `scheme-assets`:
   `rg -n --glob '!collab/**' --glob '!docs/**' 'datomworld\.demo\.earth-moon-(host(-vm)?|vm|batch(-core)?|scene|session|input|mac|scheme-assets)\b' src test demo tools`

## Output Format
Confirm `M7` and `m4` as `CLOSED` and output `CONFIRM: READY_FOR_IMPLEMENTATION` (or `REQUEST_SPEC_REVISIONS` only if a concrete defect remains).
