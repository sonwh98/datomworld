Created-GMT: 2026-11-29 10:10:00 GMT
Created-Local: 2026-11-29 17:10:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: input-gui fix — primary-button gate + bounded --frames (review round 2)

Role: Clojure/Jolt engineer. The working tree in ~/ci/datomworld-input (branch input-gui)
already contains your input-gui implementation (uncommitted). The deepseek review found one
blocking defect + quality items. Read:
collab/dao-postgraphics/1795940100000-reviewer-inputgui-review-deepseek.deepseek-flash.stdout.log

## Blocking fix (finding 1)
demo/postgraphics_input.cljc native-packet/admit: restore the reference's primary-button gate
— voxel_input.cljc:357-363 drops mouse presses without button bit 1, :387 derives :primary?
from the active pointer set; your admit maps ANY unknown-contact :down to :down with
:primary? true hardcoded, so a secondary-button drag starts a canonical pan contact. Apply
the same gate + :primary? derivation in native-packet/admit (small), add a regression test:
right-button-down -> no canonical contact; right-drag -> no pan.

## Quality fixes (same round)
- Retry storm (postgraphics_input.jolt:30-39): drain input during retry waits
  (exit-requested? poll) so quit/Escape works within the 4.8s window.
- Modifier state sampled per queued event (sdl3.jolt:103): sample modifiers at event time or
  document the limitation — pick per the SDL event struct (timestamp carries state? the
  keyboard events carry modifiers in-struct) and implement if the struct has it.
- --frames without --auto-close must bound the run (frame budget applies regardless).

## Process-record correction
The orchestrator's "windowed 300 frames PASS" claim: correct — but record that
exit-requested? drains/discards queued SDL events during retry waits (your finding 2
observation) — i.e. the PASS was under no-retry conditions. Note it in the report.

## Gates
- JVM checks: INPUT_GUI_CHECK/SDL_CHECK lines + your new regression (right-button rejected).
- bash -lc clojure runs. Emit the FULL working-tree diff to /tmp/input-gui-fix4.patch.
- Do NOT commit (.git read-only in sandbox). No forbidden paths.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
