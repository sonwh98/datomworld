Created-GMT: 2026-11-30 03:10:00 GMT
Created-Local: 2026-11-30 10:10:00 +07
Coding-Agent: deepseek
Session-ID: 6e4b0a12-00a1-4073-a2a0-0a881d493c8e
# Task: adversarial review — windowed-demo skip semantics port (branch w3-skip-semantics, checked out here)

Role: Review (adversarial). The port: demo/postgraphics_mac.jolt + demo/earth_moon_mac.jolt
gained the occluded-frame skip semantics (retry-cap exhaustion of -10/-12/-13 -> skip frame,
no presented-geometry publication, consecutive-skip cap 1000, SDL drain during retry waits,
windowed_skip_test.clj regressions) — ported from the review-verified input demo
(demo/postgraphics_input.jolt, whose semantics deepseek previously verified).

Review the port (git diff 7c1d3d20..skipfix-review or git log -p): symmetry with the input
demo's semantics (cap value, skip transition, no publication on skip, SDL drain), any
divergence between the two demos' loops after the port, and regressions to the existing
overlay/title assertions. JVM-verify if the repo toolchain allows (bash -lc clojure runs —
postgraphics/earth_moon demo tests); else code-symmetry verification with that stated.
Note: the port was verified by the orchestrator on the real mac (postgraphics 60 frames +
earth_moon 60 frames both exit 0 with the semantics present).

Verdict: APPROVE (merge to master) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
