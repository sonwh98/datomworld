Created-GMT: 2026-12-22 07:20:00 GMT
Coding-Agent: qwen
Session-ID: pending (qwen CLI, caller-UUID)

# Task: P2 — pinned-SDK + Canvas-peer physical soak (owner-authorized, packet 1797735000000)

Role: Android/Flutter QA Engineer

## Authorization
Owner signed P1 in-session (tracker 07:15 row). The unconditional P2 soak from the packet's plan is authorized. The CONDITIONAL full GPU soak is NOT triggered (zero retained-GPU features).

## Scope (per the packet's P2 plan and the Architect disposition Block 1)
- SDK pin: confirm the repo's Flutter pin (3.47.8 via mise) satisfies the ≥ #195927 Nov-2026 readback-ANR fix; record the resolution evidence.
- Canvas-peer soak on PHYSICAL device classes: (a) Impeller Vulkan, (b) MediaTek-Mali ≤31 GLES fallback, (c) PowerVR. Each: run the five-feature demo app, exercise background/resume cycles and scroll under Canvas rendering, capture frame stats (dumpsys gfxinfo), logcat errors/ANRs, screencaps.
- HONEST CONSTRAINT: this orchestrator has ONE physical Android device, if any. Enumerate what you can actually drive; for device classes with no hardware available, deliver the exact soak script + pass/fail checklist and mark the class EXECUTION-PENDING-HARDWARE rather than faking or skipping silently.

## Deliver
Worktree /Users/sto/workspace/datomworld-p2-soak (create, branch feat/p2-canvas-soak off origin/master). The soak scripts + checklist under tools/p2-soak/; evidence artifacts under collab/dao-postgraphics/1797736400000-p2-soak-evidence/ (or a findings doc listing what is pending). Findings -> collab/dao-postgraphics/1797736400000-engineer-p2-canvas-soak.qwen.findings.md. Commit + push the branch. NO master ops. If your session has no shell, deliver scripts + handback commands as the prior rounds did.
