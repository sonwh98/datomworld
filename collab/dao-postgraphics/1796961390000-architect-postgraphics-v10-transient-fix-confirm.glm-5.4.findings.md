<!-- Promoted from the glm-5.4 stdout log by the orchestrator. Role: Architect (resumed session e8fc3982). Subject: confirmation of the transient-buffers fix round. -->
**CONFIRMED.** The commit may proceed once your reruns on the final diff are green. I have not seen their numbers. By reading, the fix round adds no blocker, major or minor defect.

This was a read-only round on the uncommitted diff at `3932e691` (+487/−66); I ran nothing. `R` is `src/cljc/dao/postgraphics/wgpu_renderer.cljc`, `T` is `test/dao/postgraphics/wgpu_renderer_test.cljc`, and `v10` is `docs/design/dao.postgraphics.v10.md`.

## 1. Per item

| Item | Verdict | Evidence |
|---|---|---|
| Finding 1, scope of the geometry follow-up | CONFIRMED | all four cases named, `v10:139` and `dao.postgraphics.wgpu.md:127` |
| Finding 2, pending entry outliving its submission | CONFIRMED | `R:564-565` in `detach-surface`; test `T:3894`, assertions `T:3909-3913` |
| Finding 3, host-model restrictions | CONFIRMED | `v10:167-168` |
| Finding 4, `handle-event` queues effects | CONFIRMED | docstring `R:2399-2401`; demo note `v10:169` |
| NIT, separate tombstone map | skipped, still open | ledger keyed two ways at `R:266-267`; `T:3238` still assumes digest-only keys |
| NIT, argument order | CONFIRMED | `R:229`; callers `R:1704`, `R:1830`, `R:1972` |
| NIT, locals shadowing `transient-ids` | CONFIRMED | renamed at `R:1979`, `R:2012`, `R:3122` |
| NIT, repeated defaults | CONFIRMED | `R:212-213`, used at `R:238`, `R:260`, `R:2535` |
| NIT, test 8 presentation | CONFIRMED | `T:4006` |
| NIT, §3.2.4 clarifications | CONFIRMED | `v10:166-167` |
| NIT, XR detach clause | CONFIRMED | `v10:166` |

- Finding 2 has a real regression test. The host's cap is 1, so without the fix the next frame is refused and `T:3913` fails. The fix covers every detach path, XR and window alike, and matches the rule for texture pins.
- Skipping the tombstone map is within my condition "the NITs the author picks". Leave it open.

## 2. Commit scope

Still holds: the same six files and nothing else. `mock_wgpu.cljc` and `terminal.cljc` carry exactly the lines I reviewed, and the fix round touched the other four. `.jolt/cpcache/k1392141558.edn` and `.jolt/cpcache/k1885010713.edn` stay untracked.

## 3. New defects

No BLOCKER, MAJOR or MINOR. Two NITs:
- `v10:166` says "XR surface detach releases pending pins". The code releases on any surface detach, and the new test uses a plain window. Say "detaching a surface, XR or not".
- The §7 row at `v10:272` does not list `v10-transient-secondary-timeout-releases-pending-slot`.

## 4. Pre-merge conditions

Your order works. I add one item and two reruns:

1. Commit once your reruns are green.
2. After merging `master`, rerun lint, `bb test:sub:clj dao.postgraphics` and `bb test:sub:cljs dao.postgraphics` on the merged tree. Master is ten commits ahead, and none touches the six files or `src/cljc/dao/postgraphics`, so I expect no conflict.
3. `bb demo:postgraphics-mac` passes on the merged tree. It is the only demo that drives `encode-frame`. A pass shows no regression on that path; it cannot show retirement, because that driver never flushes.
4. **Close the known-gaps row.** `master`'s `e2e5a4e3` adds an open P1 row to `docs/agents/known-gaps.md` for this defect: the arenas "never retire". After the merge, mark it closed by this branch in a docs commit. Record what stays open: transform-baked geometry vertex buffers, and the Mac demo driver not retiring. This is a seventh file, outside the six I signed. A one-row status edit needs no further review; send it back if it says more.
5. The Dart lane is green on jupiter before the branch merges into `master`.
6. Nothing else from me. Linux and Windows follow the repo's usual gates; no native or platform code changed.

The confirmation is the first 59 lines of `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-polymorphic-sundae.md`. The review round stays below it unchanged, because the collab record points there for its full text. Plan mode is still active, so I saved no round-status memory note.
