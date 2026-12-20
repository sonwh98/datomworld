Completed-GMT: 2026-12-20 03:02:20 GMT
Completed-Local: 2026-12-20 10:02:20 +07
Coding-Agent: qwen
Model: qwen-cli

# P3 ledger — amendment-named falsifiers for the U5 comparator selftest

Dispatch: `1797721000000-engineer-p3-falsifiers.prompt.md`. Both falsifiers the
amendment (§5 sanity checks, `1797705172000`) names and Ruling 4 of the gate
acceptance (`1797719800000`) put DUE BEFORE U7 RETIREMENT now exist in
`tools/p3-replay.py selftest`.

## Delivery

- Branch `feat/p3-falsifiers` (worktree `/Users/sto/workspace/datomworld-p3-falsifiers`,
  off origin/master tip `f07994995`), commit `4f6a517a`
  `test(p3): amendment-named falsifiers for the u5 comparator selftest`,
  pushed to origin (new branch). One file changed: `tools/p3-replay.py`
  (+65/−10). NO master ops; this findings note is left untracked beside the
  brief for the orchestrator.
- Minimal refactor only: selftest cases now carry their own frame pair and
  extent (`name, left, right, extent, fails, bounds`) so the NV12 case can use
  a synthetic 16×16 frame instead of the checkerboard. All five pre-existing
  cases are unchanged in substance, including the uniform +3/255 drift case,
  which is kept alongside the gamma case as the brief requires.

## New case 1 — gamma-curve drift (amendment: "gamma shift → mean/p99 fails")

`gamma-curve drift, v^1.05 in linear light`: each RGB channel of the
checkerboard frame is decoded with the piecewise sRGB EOTF, raised to the
power 1.05 in linear light, and re-encoded with the exact sRGB OETF (rounded
to 1/255). This is a monotone curve drift, distinct from the uniform offset:
black stays 0, the (200,160,100) fill moves to (198,156,95), so d(p) = 5 on
half the pixels and 0 on the other half.

Measured: max 5, mean 2.5000, p95 5, p99 5, outliers 50%, tile mean 5.
Asserted FAIL under strict, tight and loose, with the amendment-named bounds
required among tight's failures: **mean 2.5 > 1 and p99 5 > 2** (loose mean
2.5 > 2 also asserted). Verdict line:

```
PASS gamma-curve drift, v^1.05 in linear light: max 5, mean 2.5000, p99 5, outliers 50.0000%, tile 5.0000; fails loose: outliers, tile-outliers, mean, p95; strict: max; tight: outliers, tile, tile-outliers, mean, p99
```

## New case 2 — NV12 mismatched chroma siting (amendment: "strict probe fails")

`NV12 mismatched chroma siting, left vs center`: a synthetic 16×16 NV12 frame
(flat Y=128; U ramps 48→216 across chroma columns, V ramps 64→176 across
chroma rows) is decoded twice inside the selftest with BT.601 limited-range
coefficients and bilinear chroma upsampling — once honoring left siting
(chroma co-sited with the even luma column, `cx = x/2`), once assuming center
siting (`cx = (x−0.5)/2`); both center chroma vertically between the rows.
Constructed synthetically per the brief; the full fixture decoder is NOT
pulled in.

Measured: max 12, mean 8.4570, p99 12, outliers 76.95%. Asserted FAIL at the
**Strict tier (max 12 > 2/255)**, and under tight and loose as well. Verdict
line:

```
PASS NV12 mismatched chroma siting, left vs center: max 12, mean 8.4570, p99 12, outliers 76.9531%, tile 8.4570; fails loose: outliers, tile, tile-outliers, mean, p95, p99; strict: max; tight: outliers, tile, tile-outliers, mean, p99
```

## Verification (actually run, this session)

- `python3 -m py_compile tools/p3-replay.py` — clean (Python 3.9.6).
- `python3 tools/p3-replay.py selftest` — **selftest PASS**, all 7 cases green
  (5 pre-existing + 2 new FAIL-as-expected), exit 0. Full output reproduced in
  the transcript; the two new verdict lines are quoted above.
- No fixture replay directory exists in this fresh worktree (no `target/`),
  so the manifest-pinned-tiers path was exercised only through its default
  fallback (`DEFAULT_TIERS`, outlier 2, tile 32), which matches the amendment's
  Workload-A tight bounds. The manifest-driven path is code-unchanged.
- No other files touched; no test expectation weakened — the two new cases
  only add required failures.

## Notes

- Clock: real `date` reading at report time (header above); the brief's
  `Created-GMT: 2026-12-19 21:25:00` precedes completion by ~5.6 h — elapsed
  time, no drift claim.
- Ledger status for the orchestrator: gamma-drift and chroma-siting falsifiers
  are now in the replacement suite on `feat/p3-falsifiers`; the retirement
  audit's lost-coverage check (V:528) can cite commit `4f6a517a`. Merge remains
  the orchestrator's call.
