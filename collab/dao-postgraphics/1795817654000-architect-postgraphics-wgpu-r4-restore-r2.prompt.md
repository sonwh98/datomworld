Created-GMT: 2026-11-27 22:16:33 GMT
Created-Local: 2026-11-28 05:16:33 +07
Coding-Agent: codex
Session-ID: cec41825-db45-48a6-aca7-2025482838cb (resume; prior turn cut off after research, before writing)
# Task: continue the r4 restoration to completion

Your previous turn completed all research and backed up the surviving document prefix to
/tmp/dao.postgraphics.wgpu.r4-prefix, but ended BEFORE writing the restored sections. The target
file docs/design/dao.postgraphics.wgpu.md is still the truncated 123-line prefix.

Proceed now, per the original brief (collab/dao-postgraphics/1795817654000-architect-postgraphics-wgpu-r4-restore.prompt.md):
1. Complete the truncated final sentence of §3.1 (the per-frame uniform arena bullet — you noted
   arena slots need padding to the device's minUniformBufferOffsetAlignment, commonly 256 bytes,
   with 192-byte binding sizes; document that).
2. Append restored §4-§10 exactly per the original brief (18-symbol ABI table + feature-gated
   test-readback + SURF_HEADLESS mode, two-phase replay validation, subresource-overlap mipmap
   rule, narrowed WGSL reuse, the six namespaces with the injected :f32-bits seam, build matrix
   with blocking-FFI GC constraint, P0+W0a/W0b+ W1-W5 slice plan with pre-freeze capability
   fixtures, updated open risks).
3. Edit ONLY docs/design/dao.postgraphics.wgpu.md. Do not modify §1-§3.1 beyond completing the
   one truncated sentence.
4. Verify afterwards: `git diff --stat` on the file (it is untracked, so instead check
   `wc -l` grew well past 123 and `grep -c '^## ' docs/design/dao.postgraphics.wgpu.md` shows
   sections 1-10), and print the completeness checklist.
5. Emit the full completion report per the original brief (Completed-GMT header first).

Do the work directly and completely in this turn; do not stop after planning.
