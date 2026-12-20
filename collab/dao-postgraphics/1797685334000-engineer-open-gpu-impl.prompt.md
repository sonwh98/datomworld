Created-GMT: 2026-12-19 14:01:00 GMT
Created-Local: 2026-12-19 22:01:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread; capture JSONL)
# Task: Implement dao.nao.wgpu/open-gpu! (mock-first) per committed §1.2
Role: Frontend & Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-19 22:01 +07 | Status: active | Rationale: codex pool free; contract fresh from your own dual-role review (thread 01a28e4b) — implement what you specified; chain8/D2 untouched by this slice

## Contract (read first, implement exactly — NO redesign)
docs/design/dao.nao.wgpu.md §1.2 (committed fc6cbe69): declarative selection map {:power :backend :surface :features :limits}; :facts override = {:writer r... :reader :admission} triple; cursor-before-create via (stream/cursor r :dao.stream/newest); default fresh local evicting :local/wgpu-facts stream per open with ONE published default admission policy (you choose concrete finite bounds — entry count, retained payload bytes, max fact/diagnostic size — document them in the ns docstring + findings; evict-oldest enforcement); outcome maps (:ok shape with :gpu/:facts/:cursor; :invalid-spec; :not-found; non-ok pass-through; failed facts-create or mint never starts create!); host-local static :backend dispatch, no registry; :mock selects dao.nao.wgpu.mock NOW — :webgpu/:wgpu-rs/:headless return :dao.stream/not-found on targets lacking the implementation (CLJS web ns exists on a NOT-YET-MERGED branch — do not reference it); fresh logical GPU identity per open, no pooling, exclusive surface bindings; close ownership per §1.2 final bullet (default stream closed after final owed deposits, caller streams untouched, gaps never release custody).
Also read: review findings 1797683700000 (Section B effort notes), §3 (creation/identity), §4 (outcomes, retention), §8.1 table row.

## Worktree
New branch feat/postgraphics-v11-open-gpu off origin/master (2c6a4e506). Files: NEW src/cljc/dao/nao/wgpu.cljc (facade) + NEW test/dao/nao/wgpu/open_gpu_test.cljc; NO other files (no bb.edn, no D2-branch paths).

## Tests (portable, four-runtime)
Include §9 gate-1 fixtures: constructor fixture depositing :ready before return (and separately :lost) — returned cursor observes the retained fact; second reader at same cursor agrees; REVERSED-ORDER control minting newest after the deposit misses it; failed-mint leaves constructor uncalled; malformed selection -> :invalid-spec; :backend :webgpu on JVM -> :not-found; forced default-stream eviction yields §4.1 gap; close semantics: default stream readable through tail after close, caller-supplied stream left open.

## Verify + deliver
Focused lanes JVM + Node + Dart + pinned Jolt (45fe5194) on the new ns (exact counts); kondo; dependency audit unchanged (facade must not import anything forbidden — it composes mock/boundary only). Commit (feat(nao-wgpu): add open-gpu ergonomic entry point per section 1.2), push branch. NO master ops. Findings -> collab/dao-postgraphics/1797685260000-engineer-open-gpu-impl.gpt-6.2-sol.findings.md: Completed header; chosen default admission bounds + rationale; per-requirement conformance table to §1.2 bullets; four-runtime counts; LOC vs the review's 210-330 estimate; anything §1.2 left ambiguous that you had to decide (flag, do not invent contract).
