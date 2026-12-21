Created-GMT: 2026-12-22 08:35:00 GMT
Coding-Agent: agy
Session-ID: pending (agy)

# Task: Cross-family review — feat/ios-launcher-app (GLM author; non-GLM reviewer required)

Role: Independent Reviewer (Gemini family). The iOS launcher app round delivered M1+M2: the earth-moon WGPU animation as a real iOS app on the simulator with dao.gui.event drag rotation.

## Read-first
- Brief: collab/dao-postgraphics/1797729000000-engineer-ios-launcher-app.prompt.md (the binding law table)
- Findings: collab/dao-postgraphics/1797729000000-engineer-ios-launcher-app.glm-5.4.findings.md (on the branch)
- Evidence: collab/dao-postgraphics/1797729000000-engineer-ios-launcher-app-evidence/ (M1 + m2-orbit screencaps, screen recording, status.log)
- Code: git diff origin/master...origin/feat/ios-launcher-app

## Law checklist (binding — owner directives)
1. **Two-column law**: every line of Swift fits "host effects ONLY" (lifecycle, UIView/CAMetalLayer handoff, raw UITouch facts) or "WGPU renders everything". FORBIDDEN list honored: no SwiftUI/SpriteKit scene drawing, no Swift-side camera/scene math, no CPU blits, no hand-built Swift renderer.
2. **dao.gui.event gesture routing**: raw normalized :input/pointer facts only from UIKit; no gesture recognizers for the rotation interaction; the pan interpretation is portable (earth_moon_input + dao.gui.event, shared core CONSUMED not forked — the orbit opt-in {:drag-action :orbit} is master's, one-argument).
3. **Architecture**: archive-link (iOS cannot spawn processes) — verify no child-process remnants and no Chez/jolt/wgpu duplication; the batch ABI bound statically with no shared-core edit; JOLT_WGPU_LIBRARY=self-path trick legitimate.
4. **Main-thread shape**: jolt loop on main per surface.rs:363-388 (UIKit attach requirement), hands the thread back between frames.
5. **Gates honesty**: xcodebuild test 13/0 claims — spot-check the numbers against the xcodebuild logs in the evidence dir; the 4-runs-to-green history and the disclosed test-design defects (fixed, not weakened); the 190s cold-launch figure stated plainly; machine-type line present in a log before tpb64l is claimed.
6. **Shared-core purity**: zero changes to src/cljc shared files (the orbit consume is parameters only); any drift is P0.

## Deliver
Severity-ranked findings (P0/P1/P2/P3), verdict READY or CHANGES-REQUIRED, to
collab/dao-postgraphics/1797737000000-reviewer-ios-launcher-app.gemini-4-neon-high.findings.md
in /Users/sto/workspace/datomworld. READ-ONLY apart from that file.
