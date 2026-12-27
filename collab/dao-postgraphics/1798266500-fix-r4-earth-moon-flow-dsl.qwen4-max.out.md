All static checks pass. The work is complete — here is the handback.

## Verification limit (first, per project no-shell discipline)

`run_shell_command` and `monitor` are both turned off in this session, so **no tests were executed**. Per the project skill `verify-clj-refactor-without-compiler`, I did not delegate to a subagent assuming a shell. Instead I verified by anchored-regex paren counts with negative controls, full re-reads of every edited form, and dangling-reference/alias/reader-precedence sweeps. Run this to confirm (G0, single namespace / single deftest):

```sh
clojure -M:test -n datomworld.demo.earth-moon-host-test
clojure -M:test -n datomworld.demo.earth-moon-host-test \
  -v datomworld.demo.earth-moon-host-test/r3-ownership-transfer-linearization-and-cursor-validation
```

## Changes — `src/cljc/datomworld/demo/earth_moon_host.cljc` (1633 → 1664 lines)

**P1 #1 — `pump!` retirement recheck (now lines 811–866; brief cited 794–821, drifted by prior rounds).** Replaced the batch `drain-requests!` + `doseq` with a per-request loop: `(when-not (retired? host))` guards every `stream/next` read (line 828), the cursor advances one request at a time, and `(when (and reply (not (retired? host))) …)` (line 839) guards reply publication/`step-flow!` after `interpret!`. A mid-batch handoff in `:on-reply` stops the sender at the next `recur` **without consuming request N+1**, so undispatched requests stay on `:earth-moon/requests` for the receiver's transferred cursor. Non-`ok`/`blocked`/`end` outcomes still throw the same `"Earth/Moon VM request read failed"` message as the old drain. Removed the now-unused `drain-fn` binding; docstring updated.

**P1 #2 — atomic single-use transfer.**
- `retire-connection!` (lines 409–416): `(reset! …)` → `(boolean (and retired?* (compare-and-set! retired?* false true)))`; returns whether this call claimed the retirement. Repo-wide grep confirms the only caller is `attach-vm-connection`.
- `attach-vm-connection`: early `(when (retired? pred) (throw … {:reason :predecessor-already-retired}))` before boot (lines 558–561), and after `boot-flow!` the linearization point `(when-not (retire-connection! pred) (throw …))` (lines 577–580). The throw lands in the existing catch, which closes **only** the failed receiver's private resources (`booted` boundary reader, `vm-requests`, lifecycle, settlements) — shared facts/requests and the first receiver are untouched. Docstring extended (539–544).

**P2 — supplied-cursor validation.** New `validate-request-cursor!` (lines 150–160) probes `(stream/next requests @cursor*)` — the exact identity/position check `pump!` hits (`ringbuffer.cljc:110` `:dao.stream/cursor-mismatch`) — **without resetting the cursor atom** (reads are non-destructive). Accepts only `:dao.stream/ok`/`:blocked`; rejects invalid/mismatched/gap/end with `{:reason :invalid-request-cursor :outcome …}`. Called in `attach-vm-connection` at lines 562–563, before boot and before any retirement.

## Tests — `test/datomworld/demo/earth_moon_host_test.cljc` (1930 → 2061 lines)

New JVM-only `deftest r3-ownership-transfer-linearization-and-cursor-validation` (lines 1364–1492), inserted before `r2-p1-2`, reusing the established lift→CBOR→lower `migrate` pattern:
1. **R3 P1.1**: UCF handoff inside `:on-reply` of `:earth-moon/open` during `h1`'s `pump!` — asserts sender dispatched only `[[:earth-moon/open 1]]`, receiver inherits the identical cursor atom, pending `#{2 3}` preserved, receiver `pump!` dispatches read-asset `#2`/`#3` exactly once, async `#2` settles via `reply!`.
2. **R3 P1.2**: second attach to retired `:predecessor` throws `{:reason :predecessor-already-retired}`; first receiver stays unretired and its next `tick!` presents normally.
3. **R3 P2**: facts-stream cursor supplied as `:request-cursor` throws `{:reason :invalid-request-cursor}` with `:outcome :dao.stream/cursor-mismatch`, supplied atom unadvanced, predecessor unretired and fully operational.

## Static verification results

| Check | Result |
|---|---|
| `pump!` throw-line closer: `res\){6}$` / `res\){7}$` | 1 match / 0 — exactly 6 |
| `vreset!` closer: `\){4}$` / `\){5}$` | 1 / 0 — exactly 4 |
| Test final closer: `h1\){8}$` / `h1\){9}$` | 2 (mine + pre-existing r2-p1-1) / 0 |
| Full re-read of all edited forms (nesting traced) | PASS |
| Dangling refs (`drain-fn`/`reqs` in `pump!`, `retire-connection!` callers) | PASS — remaining hits are the unrelated VM-stage machinery |
| `:cljd` before `:clj` in both files (`#?\(:clj[^\n]*:cljd`) | 0 violations |
| Forward refs / alias shadowing (`validate-request-cursor!`, `retired?` defined before use; no local shadows an ns alias) | PASS |
| Existing handoff tests' cursors probe `:ok`/`:blocked` → still accepted | PASS by inspection |

No commits/merges/pushes; `native/jolt-wgpu/` untouched; only the two scope files edited (pre-existing working-tree modifications to `earth_moon_vm.cljc` etc. preserved).

**Risk note:** if retirement occurs inside `interpret!` itself (not `:on-reply`), the in-flight request's reply is dropped rather than published (a retired sender must never append to shared facts); the request stays pending in the receiver's VM and can be settled via `reply!`/`asset-reply!`. The next JVM run should confirm all 7 host-test namespaces plus the new deftest green.
