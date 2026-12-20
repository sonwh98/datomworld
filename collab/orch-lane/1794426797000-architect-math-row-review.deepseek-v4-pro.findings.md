Created-GMT: 2026-11-12
Role: Architect (read-only review, step 7, r2)
Model: deepseek-v4-pro
Session-ID: e4d17fd1-33fb-4cfb-a140-78959f2066f2

# Architect review — the P9 math row (f82afe44 + a954b8b0)

Repo: /Users/sto/workspace/datomworld-math (branch yang-php-math-fixes). Reviewed
`git diff 8afa5f5e..a954b8b0` against primary sources fetched this round:
php-src PHP-8.3 ext/standard/math.c and array.c, php-src PHP-8.4 math.c (to
adjudicate the "ValueError is 8.4+" gloss), and php.net/function.abs.

Note on the deliverable filename: the r2 prompt's "Deliverable" line still names
`...gpt-6.1-sol.findings.md` (an un-updated copy of the codex prompt). This
reviewer is deepseek-v4-pro (the r2 assignee; gpt-6.1-sol was re-routed after two
environment strikes), so findings are written to the model-correct
`deepseek-v4-pro` path, matching the `<ts>-<role>-<model>.findings.md` convention.

## Overall verdict: MERGE-READY

All four defects are repaired faithfully to PHP 8.3, and the ledger closure is
accurate and convention-consistent. Residuals are the engineer's own disclosed
corners plus three minor observations below; none is blocking (all P3, outside
the row's four-defect scope).

## 1. abs(PHP_INT_MIN) — float 2^63 — CONFIRMED

math.c PHP-8.3:219-220 is exactly the cited branch:
    if (Z_LVAL_P(value) == ZEND_LONG_MIN) {
        RETURN_DOUBLE(-(double)ZEND_LONG_MIN);
    }
i.e. abs(PHP_INT_MIN) returns float(9.223372036854776E+18) = 2^63, and abs(-5)
stays int, abs(-4.2) float. The port (prelude_p9.cljc ~:956-959) negates through
`php/int-result` (prelude.cljc:887-889), which returns the int when in-range and
the nearest float otherwise; `integer/neg` of PHP_INT_MIN yields 9223372036854775808,
out of range, so it crosses to the exactly-representable float 2^63. Correct, and
the exactly-1 arity check (Z_PARAM_NUMBER 1..1) was added at `php/bi-abs`
(prelude_p9.cljc:960-961). Verdict: CORRECT.

Observation (P3): the prompt's summary line "abs(PHP_INT_MIN) returns float 2^63
in 8.3, ValueError is 8.4+" is inaccurate for abs specifically. There is NO
ValueError for abs in any version — php-src PHP-8.4 math.c abs() is byte-for-byte
the same ZEND_LONG_MIN→float branch, and php.net/function.abs lists no ValueError
changelog entry (only 8.0.0 "num no longer accepts internal objects"). The
"ValueError is 8.4+" belongs to round()'s invalid-mode validation (item 2), not
abs. The engineer's own finding #1 is accurate ("no such changelog entry in any
8.x version"); only the orchestrator's gloss conjoins the two. No code impact.

## 2. round — full _php_math_round port — CONFIRMED

Port (prelude_p9.cljc:975-1066) matches math.c PHP-8.3:125-204 structurally and
arithmetically, including the subtle details:

- pre-round scale: port `pp = 14 - p9-log10-down(abs v)` (line 1059) == C
  `precision_places = 14 - php_intlog10abs(value)` (math.c:135). `p9-log10-down`
  (987-992) computes floor(log10) by decimal shifting, equivalent to
  php_intlog10abs's binary search (math.c:35-74).
- pre-round branch condition: port `(> pp places) && (< (- pp 15) places)`
  (1057-1059 region, :1062-1064) == C `precision_places > places &&
  precision_places - 15 < places` (math.c:142). Exact match.
- double rounding: the port rounds twice in the pre-round path — `p9-round-half t0`
  then `p9-round-half t1` (round-pre, :1047-1049) — which correctly mirrors C's
  TWO `php_round_helper` calls at math.c:153 and math.c:175. Not a bug.
- modes: `p9-half-adjust?` (:994-1001) maps HALF_DOWN→always, HALF_EVEN→step when
  rounded value odd, HALF_ODD→step when even, else (HALF_UP or invalid) never —
  identical to php_round_helper's HALF_DOWN/HALF_EVEN/HALF_ODD clauses
  (math.c:100-113). Invalid mode silently HALF_UP is correct for 8.3 (no mode
  guard exists in 8.3's _php_math_round), and the "ValueError is 8.4+" half of
  that claim is CONFIRMED against PHP-8.4 math.c round() (default: →
  zend_argument_value_error "must be a valid rounding mode").
- 1e15 bail-out: `p9-round-direct` returns `v` when `|t0| >= 1e15` (:1035-1039) ==
  C `if (fabs(tmp_value) >= 1e15) return value` (math.c:169-171).
- |places|>=23 text round-trip: `p9-round-text`/`p9-round-tail` (:1014-1031) emit
  "<int>.000000e<-places>" and re-parse, mirroring C `snprintf("%15fe%d", ...)` +
  zend_strtod (math.c:193-200); the width-15 space-padding C adds is cosmetic and
  strtod-neutral, so the port's unpadded text is equivalent.
- always-float, NAN/INF/-0 pass-through: `p9-math-round` (:1050-1058) returns v
  for non-finite and zero; `bi-round` wraps in `php/f` (:1067-1072), so the answer
  is always float and round(-0.4) == -0.0 holds.

Doc examples verified by hand-trace (all also pinned green): 5.045→5.05,
5.055→5.06, 345→300 (negative precision), 678→1000, 135.79→140/0, the 9.5/8.5 and
±1.55 mode tables, 2.5e-13@25→2.5e-13, 1.5@400→1.5. Verdict: CORRECT.

Residuals (engineer-disclosed, accepted): string-operand juggling follows the
engine's pre-row coercion (php/to-float) rather than Z_PARAM_NUMBER's exact
TypeError corners (residual #2); PHP_ROUND_* constants absent from the constant
table, tests use literal ints 1-4 (residual #1). Add one observation: the port's
`p9-pow10` (975-985) computes 10^n via exact integers + a correctly-rounded
int→float, whereas C's php_intpow10 uses libm `pow(10.0, n)` for n>22 (math.c:81-83),
which is not guaranteed correctly rounded — a theoretical 1-ulp divergence at
large |places| only, in the engineer's already-disclosed "absurd corners" band.

## 3. min/max — CONFIRMED

Single-array scan and error texts verified against array.c PHP-8.3:1201-1324.

- empty array → ValueError "must contain at least one element"
  (array.c:1220, 1309; zend_argument_value_error(1, ...) → "min(): Argument #1
  ($value) must contain at least one element"). Port `p9-bi-minmax` (:1143-1160)
  reproduces the exact text.
- lone non-array → TypeError "must be of type array, %s given" (array.c:1213, 1302).
  Port reuses `php/arg-array` (prelude.cljc:5188-5195), which emits
  "...must be of type array, int given" — matches the pinned text.
- zero args → ArgumentCountError "expects at least 1 argument, 0 given"
  (Z_PARAM_VARIADIC('+', ...) at array.c:1206-1208). Port emits it verbatim.
- single-array scan `p9-array-minmax` (:1136-1142) walks insertion order via
  php/array-order; variadic `p9-minmax` (:1132-1135) keeps the pre-existing php/cmp
  and strict-replace (first-of-equals wins), matching C's `zend_compare(...) < 0`
  / `> 0` and the long/double fast paths. Mixed-type examples (min(-10,false,10)=
  false, min(0,true)=0, min('hello',-1)=-1, max(1,'1')=int(1)) are correct PHP 8.3
  behavior — the "bool vs anything → convert both to bool" comparison rule is what
  makes min(-10,false,10)=false, and the port's php/cmp reproduces it (green pins).
  Verdict: CORRECT.

Observation (P3): the C single-array path uses `zend_hash_minmax`/php_data_compare,
which has nested-array/object semantics; the port scans with php/cmp. For arrays
whose elements are themselves arrays/objects the comparison could diverge — an
untested corner outside the row's scalar-array defect. No regression: the variadic
comparison is the same php/cmp used before this row.

## 4. sqrt — exact integer square root — CONFIRMED EXACT

Port `p9-sqrt-exact` (:1102-1119) is correctly rounded over the whole double range,
by construction: scale into [1,4) by exact ×4/÷4 (p9-sqrt-scale-up/down,
:1073-1083), read the 52-bit mantissa as an exact integer (xs·2^52, exact because
xs∈[1,4) has ≤52 fractional bits), integer-Newton floor-sqrt (`p9-isqrt`, :1084-1091,
correct — verified termination returns exactly floor(√t), never floor+1),
nearest-integer selection by exact squared-distance with ties-to-even
(`p9-sqrt-near`, :1092-1101), then scale back by an exact power of two. Every step
is exact, so the only rounding is the single mantissa nearest-integer step — the
same rounding IEEE/C `sqrt` performs. The negative/NAN/+INF/±0 handling in
`bi-sqrt` (:1120-1130) matches math.c's bare `RETURN_DOUBLE(sqrt(num))` (math.c:616)
plus the domain cases. Verdict: CORRECT; the "actually exact" question is answered
yes.

## 5. In-place ledger closure — ACCEPT

The row's defect-description, evidence, and owner columns are preserved verbatim;
only the closing-slice column flipped open→closed (known-gaps.md:585-587). This is
the ledger's established convention (see e.g. "closed 2026-10-14", "closed in
follow-up-1", "closed in 8g" rows), not a history rewrite — the "ValueError"
premise the engineer corrected lives in the cited retro source, not in the row's
own text, which has always read "escapes the integer range". The closure note
accurately records the four repairs and their fixtures. No append-only rule is
violated.

## 6. Scope — CONFIRMED

`git diff 8afa5f5e..a954b8b0 --stat` = prelude_p9.cljc (+209), programs_p9.cljc
(+35), builtin_surfaces_test.clj (+46), known-gaps.md (2 lines), plus the
engineer's own findings doc (162, a review artifact). No exception-ceded regions
touched; no public entry points/catalog ids/frontends added (Q6 fix-round rule).
The reported independent green run (builtin-surfaces 4/225 0F/0E, kondo 0/0,
cljstyle rc=0) is consistent with the fixtures I traced by hand.

## Residuals (all P3, none blocking)

- abs: the "ValueError is 8.4+" gloss in the routing summary is wrong for abs
  (no ValueError in any version, incl. 8.4). Documentation-level only.
- round: p9-pow10 may differ from C's libm pow by 1 ulp for |places| in (22,310];
  string/precision/mode coercion follows pre-row engine behavior, not Z_PARAM_NUMBER
  / Z_PARAM_LONG corners.
- min/max: single-array scan of nested arrays/objects via php/cmp vs
  php_data_compare is an untested divergence corner.
