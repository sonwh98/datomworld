Completed-GMT: 2026-12-29 23:28:05 GMT  
Completed-Local: 2026-12-30 06:28:05 +07  
Coding-Agent: codex (gpt-6.2-sol)  
Session-ID: `01a2c407-eb64-71d3-9bfd-449c09941b96`

Both exact and wildcard candidates still participate in the ambiguity check. When their geometry agrees, the matcher claims the exact entry first. The two-draw regression confirms identical output in both sidecar orders: `A` snaps to baseline `12`, and `B` remains unsnapped.

I independently reran the JVM suite. All **27 tests and 937 assertions passed**, and `git diff --check` passed. No blocker or major findings remain in the R5 scope.

**CONFIRM: CLEAN**