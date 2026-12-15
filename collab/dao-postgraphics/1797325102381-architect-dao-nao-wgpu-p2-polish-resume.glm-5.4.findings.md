Created-GMT: 2026-12-15 08:58:22 GMT
Created-Local: 2026-12-15 15:58:22 +0700
Coding-Agent: glm
Session-ID: 3781846c-d649-4302-83ae-4a31b0ea6f22
# Task: dao-nao-wgpu-p2-spec-polish
Role: Lead System Architect
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-15 14:50:46 +0700 | Status: completed | Rationale: Resolve qwen4-max's 3 P2 clarifications and 4 P3 nits in docs/design/dao.nao.wgpu.md (resumed after transient 502 error)

---

Completed-GMT: 2026-12-15 09:20:11 GMT
Completed-Local: 2026-12-15 16:20:11 Asia/Ho_Chi_Minh (+07)

# Resume: `docs/design/dao.nao.wgpu.md` P2 spec polish — verified and complete

The byte-for-byte check now passes on all seven hex packets in §8, `git diff --check` is clean, and nothing is committed or pushed. When I resumed, the edits were on disk but unverified: the prior verification command had been too long for the shell parser and never ran.

## Defect found and fixed on resume

The first real verification run showed that packet E, as I had generated it before the interruption, disagreed with its own prose in three bytes. I had hand-coded two enum numbers and got both wrong:

| Field | Prose says | Hex had | Corrected to |
|---|---|---|---|
| blend `dst` ×2 | `one-minus-src-alpha` | 6 (`dst`) | 5 |
| depth format | `depth24plus-stencil8` | 10 (`depth32float`) | 9 |

The existing packets A–D and the malformed-text packet were never affected.

## Verification (six in-memory `python3 -c` scripts, no scratch files)

- **Byte-for-byte:** each packet is rebuilt from the values its prose declares, with enum codes looked up by name in the doc's own tables, and compared to the hex parsed from the doc. All seven match: A 88 B, B 128 B, C 96 B, D 48 B, malformed-text 72 B, E 1176 B, F 320 B.
- **Codec rules on the doc bytes:** header lengths, record starts and tiling, 8-byte alignment, zero padding, blob packing and section exhaustion, booleans 0/1, presence 0/1, masks, `[lo hi]` pairs and strict UTF-8 all pass. The malformed-text packet is rejected only on UTF-8, and D only on its length-7 record.
- **Rejections:** all 17 rows of the D table (13 existing plus the 4 I added), both inline variants, and the unpatched packets still being accepted all behave as stated.
- **Digest:** the module digest in E is the real BLAKE3-256 of its WGSL bytes, and those bytes equal the WGSL text in the prose.
- **Prose:** 51 checks confirm the §8 numbers (record starts, blob offsets, arithmetic totals, declared values) against the hex.
- **`git diff --check`:** exit 0. `git status` shows only the doc modified, plus the orchestrator's own collab prompt and log files.

The digest was not cross-checked against the noble or JVM BLAKE3 providers, because `node` and non-`:test` Clojure invocations are permission-gated in this session. The pure-Python BLAKE3 I used matches all 17 vectors in the committed `test/resources/dao/jing/digest-table.edn`.

## The seven logged items

1. **P2, §2 + §8.** §2 now states that `bool` fields encode as u32, 0 false and 1 true. New packet E exercises `shader-module` (digest + WGSL), `sampler` with compare, and `render-pipeline` with fragment stage, two targets (one blended, one not), depth/stencil and alpha-to-coverage. New facts packet F covers `frame-submitted` and `completed-prefix`.
2. **P2, §3 limits.** Both bounds of the last row are stated to be host memory outside the §5 VRAM ledger; inline definitions still reserve module and pipeline residency.
3. **P2, §6 `last_error`.** The message is stored whole, cut at a UTF-8 scalar boundary if overlong. A short buffer returns −7 with the required length in `written` and copies nothing; success sets `written` to the copied length. I chose the −7 form over truncation because it loses no information and matches the existing rule for the other query outputs.
4. **P3, Packet A prose.** Now reads "Blob at absolute 80, section-relative offset 0, length 4 and four pad bytes".
5. **P3, §8 preamble.** Every case boots a fresh session and epoch instance; only F is E's reply within one session.
6. **P3, op 32.** Now reads "when the color's resolve bit is set".
7. **P3, §7.** Added a cross-reference to v11 §2.1 "Ephemeral local publication"; the target heading and paragraph exist.

## Changes beyond the seven items — please accept or revert

- **Depth masks clause (§2).** I added one sentence saying `readMask` and `writeMask` in `depth` are bare stencil masks, not the color `writeMask` list. E uses 255 for both, so its validity depends on this reading; the baseline browser pipeline uses the same 255 stencil masks.
- **Four rejection rows in D.** E @144 spare presence, E @708 spare boolean, F @6 fact opcode in a command packet, F @296 reason on success. D's intro now says "(E and F below)".
- **F is a fuller reply than asked.** It carries nine `acknowledged` records for E's definitions and a `presentation-outcome` record between the two named facts, so it is a plausible complete reply rather than a three-record sample.
- **E includes an MSAA pass.** Beyond the three requested records it defines views, bind-group-layout, pipeline-layout and vertex-layout, with a depth attachment and a resolve to the surface, which gives the op 32 clarification a byte-level pin.

The diff is +64/−8 lines in the one file.
