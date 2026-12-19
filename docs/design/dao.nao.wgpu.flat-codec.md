# P3 native command batches, version 1

This is the command payload for `submit_batch` in [WGPU §6.1](dao.nao.wgpu.md#61-p3-minimal-batch-abi).
The encoder receives the ordered command maps carried by admitted dispatch effects.
The receiver must decode the entire batch successfully before handing any record to execution.
This format describes transport structure. Ingress and native dispatch remain responsible for
command semantics, content identities, device-dependent limits and state. The existing Jing
CBOR version continues to identify canonical commands at ingress.

## Framing and limits

All fixed-width integers and floating-point bits are little-endian. Alignment is one byte
throughout. There is no padding. All byte lengths and collection counts are unsigned u32.

| Offset | Width | Meaning |
|---:|---:|---|
| 0 | 4 | ASCII `DWGB` |
| 4 | 2 | Version, exactly 1 |
| 6 | 2 | Reserved, exactly zero |
| 8 | 4 | Total byte length, including the header |
| 12 | 4 | Command count, 0–4096 |

Each command has a u32 payload length followed by that many bytes of the `command` row.
The batch length is at most 134,217,728 bytes. An enclosing length must be exhausted exactly.
Every read is confined to its enclosing extent. Bounds are tested before inspecting or
allocating the associated body. No prefix result is returned for a failed batch.

## Layout table

[Version 1 layout table](../../src/cljc/dao/nao/wgpu/flat_v1.cljc) is normative.
Rows define named layouts. Names beginning with `w/` in field and enum positions expand
to `dao.nao.wgpu/`. Each row specifies order from left to right.

- `record` carries fields in the written order. `?field` has a u8 presence flag
  (0 absent, 1 present) before its payload. `+type` inlines that layout on the same map.
- `switch field value:type …` writes the zero-based u8 case ordinal and its payload.
  The selected field is represented by the ordinal alone. `binding` is a tuple
  `[slot kind stages options]` encoded as slot, the `binding-kind` enum ordinal,
  `visibility-set`, then the options layout at that ordinal in the binding row.
- `choice selector:type …` writes the zero-based u8 choice ordinal and its payload.
  Selectors describe the value type (`kw`, `str`, `vec`, `num`, `nil`, `map`) or the
  presence or absence of a map field (`+field`, `-field`). The tag must match the
  decoded value and the first matching selector. `literal` carries no payload.
- `enum` writes its zero-based u8 ordinal. Entries prefixed with `#` are integers.
  `set` writes one u32 bit mask over its enum ordinals. Unassigned bits are invalid.
- `tuple` writes its fixed sequence without a count. `vector` writes the count and its
  elements in order. `dict` writes the count then key/value pairs in strictly increasing
  lexicographic order of the unsigned encoded key bytes. Duplicates are invalid.
  Vector and dictionary counts have the inclusive bounds given in their rows.
- `text` writes a byte length and strict UTF-8. Its row sets the inclusive UTF-16
  code-unit bounds. The byte length may be at most three times the upper unit bound,
  further restricted to 1 MiB. A BOM is content. `keyword` writes a boolean namespace
  presence flag, optional namespace and name, each using `name-text`.
- `blob` writes a length and raw bytes. Each blob and the sum of blob bytes in one
  command are bounded by 32 MiB. The portable API exposes decoded payloads as canonical
  padded Base64. `hex32` writes 32 opaque bytes, exposed as lowercase hex text.
- `u32`, `positive` and `i32` are four bytes (positive u32 excludes zero, i32 is
  two's complement). `pair` and `revision` carry low u32 then high u32. A revision pair
  cannot be zero. Pairs stay split on the portable side. No conversion through a
  floating-point u64 is allowed. `bool` is a u8, 0 or 1.
- `float` and `half-range` write binary64. The finite absolute value may be at most
  3.4028234663852886e38 or 65504 respectively. Both signs of input zero encode as
  positive zero. A negative-zero bit pattern is invalid on the wire.
  The portable decoder returns integral values in the inclusive range
  −9,007,199,254,740,991 to 9,007,199,254,740,991 via `long`, matching command
  canonicalization. Rust returns `Value::Float(f64)` for every binary64 field.

A scalar string ID uses `id-text` (1–256 UTF-16 code units). A string inside a
vector ID uses the wider `name-text` (0–1,048,576 UTF-16 code units), subject to
the 1 MiB UTF-8 byte limit. Logical ID admission places no length bound on
individual vector string elements. The transport refuses elements beyond its
limits with `bounds`.

Texture puts always carry mips and samples, defaulting to 1. Passes always carry the
upload vector and present flag, defaulting to empty and false. An explicit nil resolve
uses the nil choice. Other omitted optional fields stay absent. Backing handles,
capabilities and outcome facts are outside the command payload.

Both decoders classify malformed input as `truncated` (read beyond declared envelope),
`bad-header` (magic, flags or bytes beyond declared batch size), `bad-version`,
`bad-enum` (case, choice, enum or mask outside its table), `bounds` (limit exceeded)
or `invalid` (other noncanonical data or leftover bytes inside a declared envelope).
Unexpected portable codec exceptions propagate without exposing a partial result.
