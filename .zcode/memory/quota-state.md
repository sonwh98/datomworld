# Delegate quota state + pool topology (corrected per owner + team.md, 2026-12-01)

- **agy quota topology** (docs/agents/team.md "Available Subscriptions", owner 2026-12-01):
  - agy is a FLAT subscription — use freely within budget; not a scarce meter.
  - `gemini-4-neon` and `gemini-4-hydrogen` share ONE fast-resetting quota window;
    `gemini-4-argon` has a separate, longer-resetting pool. Prefer **Hydrogen over Neon**
    for speed/token efficiency — Hydrogen is NOT extra capacity.
  - **darkstar and jupiter draw the SAME agy quota** (owner: "same quota as darkstar";
    consistent with delegate-invocation-reference: darkstar shares shiva's or jupiter's
    pool). jupiter's agy adds NO capacity — it's only useful for locality (files on
    jupiter), not quota headroom. shiva likewise same meter unless owner says otherwise.
  - agy on jupiter: OAuth login completed 2026-12-01 (probe SUCCESS, gemini-4-carbon-medium).
  - **darkstar agy model catalog: NO gemini-4-argon-\* tiers** (only orchestrator-argon,
    reserved for orchestration). So on darkstar the delegate pools are neon+hydrogen
    (one fast window) only; when that window caps, agy is unavailable on darkstar and
    the reviewer/implementation falls to codex (different lane) or deepseek per owner
    rule. Verified 2026-12-01 via `agy models`.
  - The 2026-12-01 "Individual quota reached / resets 67h" 429 on gemini-4-neon-high was a
    neon/hydrogen-window cap after the big W0a lane (~84% of overall quota remained).
    Lesson: on agy 429 switch to the ARGON pool (separate window) or wait for the fast
    reset — not to Hydrogen (same window as Neon), and not across hosts (same quota).
- **codex:** ALL models (astra/sol/terra/luna) draw ONE shared pool; a cut darkens every
  seat at once. Owner reset it 2026-11-30 evening; heavy use burns the shared meter for
  all seats — prefer lighter models (luna/terra) unless the task is the hardest tier.
- **deepseek:** ONE shared meter across all three hosts (darkstar/shiva/jupiter sessions
  are the same quota). Authorized fallback only (owner rule: reserve for codex/agy out).
- **glm:** orchestration only (owner rule).
- **Host dispatch notes:** jupiter = `ssh jupiter.stigmergy.systems` (no ssh alias),
  worktrees ~/ci/, agy+codex at ~/.local/bin (rust via rustup, installed 2026-12-01);
  jupiter/shiva build Android AND iOS (owner); main jupiter clone ~/ci/datomworld often
  carries other seats' uncommitted work — always use a fresh linked worktree.
