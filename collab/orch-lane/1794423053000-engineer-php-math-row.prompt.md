Created-GMT: 2026-11-11 18:50:53 GMT
Created-Local: 2026-11-12 01:50:53 +0700 (+0700)
Coding-Agent: glm
Session-ID: 56a14614-1db8-4ba9-a32e-56073390b505

# Task: yang.php P9 math builtins — close the open P2 ledger row

Role: Engineer (implementation, yang.php)

Implementers:
- Model: glm-5.3 | Assigned: 2026-11-12 01:50:53 +0700 | Status: active | Rationale: proven lane this session; the row is scoped, arithmetic-heavy (its strength per team.md); reviewer independence: sol reviews

Worktree: /Users/sto/workspace/datomworld-math (branch yang-php-math-fixes @ 8afa5f5e). One writer; commit here; push at first commit.

## The row of record (docs/agents/known-gaps.md, open P2)
"P9 math builtins fail outside the tiny fixtures: abs(PHP_INT_MIN) escapes the PHP integer range (prelude_p9.cljc:956 negates without saturation), round ignores precision and mode (prelude_p9.cljc:962-963 rounds to integer only), min([3,1,2])/max of a single array returns the array instead of scanning it (prelude_p9.cljc:967-969), and sqrt is a fixed 40-step Newton iteration grossly inaccurate for large/small magnitudes."

## Spec (verify each against PHP 8.3 documentation BEFORE coding; TDD: failing test first, run ONLY the failing test during iteration)
1. **abs**: PHP 8.3 abs() on PHP_INT_MIN throws ValueError ("Argument #1 ($num) is too large"). Implement the overflow detection, not wrapping.
2. **round(float $num, int $precision = 0, int $mode = PHP_ROUND_HALF_UP)**: implement precision (negative precision rounds to tens/hundreds...) and the four modes (HALF_UP, HALF_DOWN, HALF_EVEN, HALF_ODD) per the PHP docs' exact tie behavior.
3. **min/max**: a single ARRAY argument scans the array (values compared with PHP's standard comparison); mixed array-or-variadic per the signature.
4. **sqrt**: replace the fixed 40-step loop with an accurate algorithm (appropriate for the engine's number representation — read src/cljc/yang/php/antlr/prelude_p9.cljc's numeric model first; if the engine carries doubles, the host sqrt or a converging method with a proper epsilon is right; state what you chose and why in findings).
5. Negative-number sqrt → NAN per PHP (domain warning in 8.3? verify: PHP 8.3 sqrt(-1) returns NAN — no exception).

## Hard rules
- Touched files: src/cljc/yang/php/antlr/prelude_p9.cljc, test/yang/php/antlr/programs_p9.cljc (or the focused p9 test namespaces), docs/agents/known-gaps.md (close the row: append-only, row-wise — mark THIS row closed citing your commits; never touch other rows). Nothing else without stopping and reporting.
- prelude.cljc and all exception-track ceded regions are OTHER tracks' — do not touch.
- Suite-scale runs are remote-only; you run focused namespaces + kondo + cljstyle locally only.
- FOREGROUND commands with explicit timeouts; do not background anything.

## Deliverables
- Commit(s) on yang-php-math-fixes; push.
- Findings: collab/orch-lane/1794423053000-engineer-php-math-row.glm-5.3.findings.md (header fields; per-item verdict with the PHP-doc citation; the sqrt approach rationale).
