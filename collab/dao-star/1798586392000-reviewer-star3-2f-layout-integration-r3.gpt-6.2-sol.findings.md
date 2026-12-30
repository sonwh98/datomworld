Completed-GMT: 2026-12-29 23:20:47 GMT  
Completed-Local: 2026-12-30 06:20:47 +07  
Coding-Agent: codex (gpt-6.2-sol)  
Session-ID: `01a2c407-eb64-71d3-9bfd-449c09941b96`

All three R2 repros are fixed. The malformed `:rows` value is rejected across the requested APIs, reversing conflicting same-origin text placements gives the same unsnapped result, and caller-supplied clipping converts to physical coordinates once. I independently reran the JVM suite: **26 tests, 914 assertions, zero failures or errors**. `git diff --check` passed.

**MAJOR — The ambiguity fix makes ordinary text lowering quadratic.** Each aligned text draw scans the full placement vector, even when every entry is distinct and already in draw order. An instrumented run measured **5,150 candidate checks for 100 draws** and **20,300 for 200**. Index the sidecar once by snapped origin and text, accounting for entries without a text value, then check ambiguity among the relevant unclaimed candidates. Add a regression that counts candidate checks for distinct in-order draws while retaining the reversed-entry test. [src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3853](/Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3853)

**REQUEST_CHANGES**