Created-GMT: 2026-12-15 09:21:41 GMT
Created-Local: 2026-12-15 16:21:41 +0700
Coding-Agent: qwen
Session-ID: f6990253-f1ec-4b79-bbbe-e7be5e96d032
# Task: dao-nao-wgpu-p2-spec-polish-review
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 16:21:41 +0700 | Status: completed | Rationale: Cross-family Architect review of glm-5.4 P2/P3 spec polish on docs/design/dao.nao.wgpu.md

---

Completed-GMT: 2026-12-15 09:54:00 GMT
Completed-Local: 2026-12-15 16:54:00 Asia/Ho_Chi_Minh (+07)

# P2 polish review — `docs/design/dao.nao.wgpu.md` (477 lines, base `a8f3b1b3`)

Verdict: **APPROVE**. All 3 P2 clarifications and 4 P3 nits from my Track A review (`1797254803504-…qwen4-max.findings.md`) are cleanly resolved. All seven §8 packets and all 17 D rejection patches verify by independent manual byte-level inspection. All 4 extra changes: **ACCEPT**. Zero P0/P1/P2 defects; two P3 notes below, neither blocking.

## 1. The seven tracked items — all resolved

| Item | Where | Verification |
|---|---|---|
| P2 `bool` encoding | line 40 | "`bool` fields encode as u32, 0 false and 1 true" — explicit; exercised by E (depth write, alphaToCoverage, dynamic, multi) and pinned by D row E@708. |
| P2 golden E + F | lines 420–470 | E carries `shader-module` (H digest + T WGSL), `sampler` w/ `?compare`, `render-pipeline` w/ fragment + 2 targets + blend + depth/stencil; F carries `frame-submitted` + `completed-prefix`. Byte-verified below. |
| P2 host vs device memory | lines 200, 202, 236 | Line 202 explicitly places both last-row bounds (32 MiB descriptor/pass-metadata, 128 MiB held bytes) outside the §5 512 MiB VRAM ledger, while inline realization still reserves module/pipeline residency. Consistent with §5 line 236 ("Structural metadata has zero VRAM charge in its bounded host cache") and v11 §6.1. |
| P2 `last_error` overflow | line 279 | All-or-nothing rule pinned: short buffer → −7, `written` = required length, nothing copied, message stays pending; success → `written` = copied length; scalar-boundary cut for overlong native messages at storage. Consistent with the unified `(dst, cap, written)` rule for capabilities/poll. The −7-over-truncation choice is sound and information-preserving. |
| P3 A prose offsets | line 361 | "Blob at absolute 80, section-relative offset 0, length 4 and four pad bytes" — matches hex exactly. |
| P3 fresh-session preamble | line 359 | "Every case boots a fresh session and epoch instance at epoch 4 … only F is E's reply inside one session" — resolves the monotone-request replay concern (A=2^53+1, B=902, C=903, E=904, F echoes 904). |
| P3 op 32 resolve bit | line 119 | "followed by a second selector when the color's resolve bit is set (single-sample resolve destination, including the current surface)" — byte-pinned by E pass mask 3. |
| P3 §7 cross-ref | line 304 | Links v11 §2.1 anchor `#21-values-identities-and-admission`, quotes "Ephemeral local publication"; heading and paragraph exist in `docs/design/dao.postgraphics.v11.md` (line 54 / "Ephemeral local publication" paragraph), and the paraphrase (never content hash/persistent identity, pins released on settlement, bounded outstanding work) is faithful. |

## 2. Independent byte-level verification (manual; no shell available in this session)

I rebuilt every packet from its prose against the §2/§3 rules and compared to the hex, field by field:

- **A (88 B):** header request `[1 2097152]` = 2^53+1 ✓; records @40 (op 64, len 32, buffer [20 0], offset 0, B-ref [0,4]) and @72 (op 80, len 8); blob @80 = `11223344` + 4 pad; 40+32+8+8=88 ✓.
- **B (128 B):** request 902, surface (2,7), count 5; pass record len 48 = 8+40 exact (passId 1, count 1, mask 0, selector 0, load=1 clear, store=0 store, F4 [0,0,0,1] = `0000803f`); records 40,88,104,112,120 (68/79/80/81) ✓; empty blob section at total ✓.
- **C (96 B):** op 99 len 56 = 8+48 exact (source 21, staging 22, mip/layer 0, rect 1,2,3,4, format 0, stride `00010000`=256) ✓.
- **D base (48 B):** op 80 record with len 7 < 8 → rejected ✓. All 17 patch offsets land on the claimed fields: A@4 version, @6 flags, @32 count, @36 blob_start=72 (overlaps record 2), @40 opcode, @42 record flags, @48 null ID, @64 blob offset 1 (misaligned), @68 length overflow, @87 last pad byte; B@20 generation 7→6, @56 mask bit 9 (spare, bits 0..8 only); C@92 stride 256→12; **E@144** = `?compare` presence (144 = 96+48, sampler payload offset 40) ✓; **E@708** = alphaToCoverage bool (708 = 440+268, last payload field) ✓; **F@6** = flags 1→0 ✓; **F@296** = `?reason` presence on success (296 = 272+24) ✓. Truncation/trailing-junk variants and the C0 AF overlong-UTF-8 diagnostic packet (op 140, len 24, reason 0, B-ref [0,2], blob @64, total 72) all check out.
- **E (1176 B):** all 15 record starts reproduce from payload-derived round-ups: 40,96,152,200,248,296,360,392,440,712,840,856,872,880,888; blob_start 896. Enum codes verified against the §2 tables, including the two the implementer corrected: blend dst = 5 (`one-minus-src-alpha`) ×2 and depth format = 9 (`depth24plus-stencil8`). Sampler (0,2,1,1,1,0, LOD 0/8, compare 3), views (dimension 0, aspect 0, counts 1), BGL (binding 0 comparison visibility 2; binding 1 uniform visibility 3, minSize 256, dynamic 0), pipeline (targets `0f000000`/`09000000`, writeMask 15/9, blend ops 0, factors 4/5 and 1/5, topology 0, front 0, cull 2, faces [3,0,0,2]/[7,1,3,4], masks 255/255, bias `feffffff`=−2, slope `0000c03f`=1.5, samples 4, sampleMask `ffffffff`, alphaToCoverage 1). Pass: mask 3 = depth bit 0 + color-0 resolve bit 1; color 0 clear/discard [0.5,0.25,0.125,1] (`0000003f 0000803e 0000003e 0000803f`) + second selector 0; color 1 clear/store zeros; depth view 32, loads 1/1, stores 1/1, clearDepth 1.0, clearStencil 0 ✓. WGSL blob decodes to exactly the 256 ASCII bytes of the prose string; blob refs [0,256],[256,7],[264,7],[272,5] in first-reference order (module digest/WGSL, vs_main, fs_main, scale); section 256+8+8+8=280; 896+280=1176=`98040000` ✓. All padding zero, all u64 `[lo hi]` little-endian.
- **F (320 B):** flags 1, echo of E's epoch/slot/generation/request; nine op-129 records (len 24 = 8+16) with [5 30][4 31][3 32][3 33][3 34][6 35][7 36][8 37][10 38] — exactly the ack set §3 requires for E's nine realized definitions; op 132 seq 1; op 133 len 40 (attempt 904 = request per §3, result 0, milestone 2 `native-present-return`, reason absent); op 134 seq 1. 40+9×24+16+32+16=320=`40010000` ✓.

**BLAKE3 caveat:** no shell/code execution is available in this session, so I could not recompute the E module digest `786384e4…d4011101`. I verified everything around it: the WGSL bytes are exactly the prose text (256 bytes, pure ASCII, strict UTF-8, no NUL), the H field is 32 inline raw bytes, and the blob length/reference arithmetic is exact. The digest value rests on the implementer's pure-Python BLAKE3, which they report matches all 17 vectors in the committed `test/resources/dao/jing/digest-table.edn` (file present). The P2 codec gate must re-verify this digest against the noble/JVM providers anyway; treat that as a standing gate item, not a defect.

**Source-contract cross-check:** the prompt's `/Users/sto/workspace/datomworld/docs/design/dao.postgraphics.v11.md` path is outside my permitted directories (read attempts declined). I used the worktree copy `docs/design/dao.postgraphics.v11.md` — the same file the design doc's relative links resolve to — and checked §2.1 (ephemeral publication, canonicalization) and §6/§6.1/§6.4 (inline-definition metadata host cache, per-entry specialization, 40-byte header, 18 exports, readback). No divergence found.

## 3. Adjudication of the 4 extra changes

1. **Depth masks clause (§2, line 40): ACCEPT.** Resolves a real name collision (`depth.writeMask` vs the color `writeMask` mask-list); without it E's bare 255/255 would be ambiguous. Matches WebGPU stencil-mask semantics and the baseline browser pipeline.
2. **Four extra D rejection rows (lines 408–411): ACCEPT.** Each offset verified above; they pin four distinct rules (spare presence, spare boolean, facts/commands flag separation, reason-iff-failure) that no existing row covered. Intro "(E and F below)" updated correctly.
3. **Full 9-ack + outcome reply in F: ACCEPT.** Consistent with §3's ack-every-realized-definition rule and fact ordering; attempt=request correlation and milestone default are correct; makes F a realistic complete reply rather than a toy sample. Arithmetic verified.
4. **MSAA pass in E: ACCEPT.** The supporting definitions (views, BGL, pipeline-layout, vertex-layout) are the minimum needed to make the three requested records realizable, and the pass gives the op-32 resolve-bit clarification a byte-level pin (mask 3, second selector 0 to the single-sample current surface, 4-sample attachments, depth/stencil load/store). Within all §3 limits (2 colors ≤ 8, samples 4, legal mask bits). No draw in the pass is legal — attachments, not draws, are required.

The implementer's self-reported resume fix (blend dst 6→5, depth format 10→9) is confirmed correct in the current bytes; no residue of the wrong values remains.

## 4. Findings

**P0: none. P1: none. P2: none.**

- **P3-1 | §6 line 279 | optional wording.** The two-stage message rule (native message cut at a scalar boundary to ≤4096 at storage; query then all-or-nothing −7) is consistent, but the −7 retry path for `last_error` is only reachable when `cap` < stored length ≤ 4096. One clarifying sentence would make that interaction explicit. Non-blocking; the rule as written admits no contradictory reading.
- **P3-2 | §8 E, lines 422/424 | evidence note.** The module digest could not be independently recomputed in this read-only session (no execution tool). WGSL bytes, length, encoding and placement are verified; re-verify the BLAKE3-256 value against noble/JVM providers at the P2 codec gate, as the acceptance section already requires independent encoder/reader conformance.

## 5. Verdict

**APPROVE.** The seven tracked items are resolved exactly as specified, the four extra changes are all accepted, and every byte of §8 (A–F, the 17 rejection patches, both inline variants, and the malformed-text packet) is internally consistent with the §2/§3 codec rules and the prose. The two P3 notes are non-blocking. Remaining representation-freeze gates are unchanged: independent portable encoder + Rust reader conformance, digest cross-provider check, and the v11 §9 platform evidence.
