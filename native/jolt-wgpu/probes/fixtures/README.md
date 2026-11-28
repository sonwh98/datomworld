# Shared structural replay corpus, version 1

`replay-v1.bin` is a language-neutral container for W0a Rust, the W1 mock,
and the future browser decoder. Regenerate with `python3 generate.py`.
All integer fields are tightly packed little-endian, without alignment padding.

Container header: ASCII `JWC1` (4 bytes), `u32 case_count` (4 bytes).
Each case: `u16 name_byte_length`, `i32 expected_structural_code`,
`u32 payload_byte_length`, then ASCII name bytes and raw §5.2 command bytes.
There is no terminator or trailing padding. Expected 0 means structural acceptance
only: resource IDs are placeholders, not populated GPU resources. Expected -7
must be rejected before registry lookup or queue submission.

The full frame contains all 12 opcodes, including both draw forms and an index
binding. Every shorter byte prefix is present; the 12-byte empty frame header is
valid, while all other prefixes fail structurally. This includes all 12 record
start boundaries, every partial field, and EOF inside a pass. Additional cases
cover nesting, unknown opcodes, unmatched END_PASS, draw outside a pass, ID and
enum domains, slot 1 refusal, and NaN/+Inf/-Inf at each clear/viewport float slot.
This is the **structural subset**, not a claim to cover all Phase-2 §5.6 defects.
