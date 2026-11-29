Created-GMT: 2026-11-28 19:23:00 GMT
Created-Local: 2026-11-29 02:23:00 +07
Coding-Agent: codex
Session-ID: 01a22368-ef84-79a3-b2a0-c83167eb5cf7 (resume of your W0a/part-2 session)
# Task: W2-pre — implement SURF_WINDOW attach + present lifecycle (macOS Metal)

W2 (live SDL3 window demo) stopped at the gap you documented: context.rs:168 rejects every
non-headless kind. Implement the macOS window path in the native crate, worktree
/Users/sto/workspace/datomworld-pt-w0a (now detached at cc360153 — the merge including your
part-2 commit; rebase if needed: git fetch origin && git rebase origin/master).

Scope (r4 §4.2 attach_surface / §4.4 acquisition outcomes / §3.5 epochs):
1. attach_surface kind SURF_WINDOW (=1 AppKit, a = NSView*): build the raw-window-handle
   (0.6) surface from the view pointer on macOS Metal; create + configure the surface with
   the passed width/height (composite/alpha per §5.4 surface cfg); return a fresh
   :surface-epoch (increment per attach; keep :device-epoch separate per the part-2 decoupling).
2. submit-frame on a windowed context: acquire CurrentSurfaceTexture, render the decoded
   passes, present; map outcomes per §4.4 (Suboptimal -> present + reconfigure +
   surface_reconfigured record; Timeout/Occluded -> no presentation, -12/-13; Lost -> -9).
3. resize: reconfigure + auto-recreate default depth (§4.2/§4.4); Outdated -> -10 path.
4. Keep ALL existing headless gates green (cargo test + bb probe + corpus 274/274).
5. Add a windowed unit test ONLY if it can run without a real display attachment (a real
   window test belongs to the W2 demo slice, not the crate); otherwise extend the probe
   summary lines with attach/present coverage notes and mark the windowed e2e as W2-demo-gated.

Gates: cargo build --release --locked && cargo test -p jolt-wgpu --locked && bb build:jolt-wgpu
&& bb probe:jolt-wgpu all exit 0. Commit with Cargo.lock. Do not touch bb.edn/src/cljc/src/jolt.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
