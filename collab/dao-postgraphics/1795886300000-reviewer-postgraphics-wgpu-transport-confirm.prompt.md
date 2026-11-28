Created-GMT: 2026-11-28 17:20:00 GMT
Created-Local: 2026-11-29 00:20:00 +07
Coding-Agent: agy
Session-ID: e923ea09-c1a8-4c0b-a0a6-20453712c47e (resume — your transport-swap review)
# Task: confirm the transport-swap fix round on docs/design/dao.postgraphics.wgpu.md

The fix round you specified was applied by the codex author (independent family). The file is
now 615 lines; §3.5 Transport-Swap Contract inserted at :191-223; §§4-6 report byte-identical.
Re-read docs/design/dao.postgraphics.wgpu.md and verify each of your findings T1-T8 (CONFIRMED /
NOT CONFIRMED, file:line evidence), the §3.5 section's fidelity to your draft (per-channel
obligations, poll demotion, exhaustive append!/ack-timeout/disconnect rules, codec + size
ceilings, in-process-only labeling), cross-reference consistency after renumbering, and scan
for new defects (especially: T2 poll demotion vs §4.2's :blocking poll entry and W0a gates;
T3 pipelining vs the two-phase validator's -2 dependent-failure path). Then the final verdict:
transport-agnostic and ready for sign-off, or remaining corrections.

Do not edit files. Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
