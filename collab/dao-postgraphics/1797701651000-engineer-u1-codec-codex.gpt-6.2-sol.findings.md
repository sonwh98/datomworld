Completed-GMT: 2026-12-19 17:45:25 GMT
Completed-Local: 2026-12-20 00:45:25 +0700
Coding-Agent: codex
Model: gpt-6.2-sol
Session-ID: pending (Codex thread)

# P3 U1 flat command codec and independent reader

The feature branch started at `b155a059e74cf758031f459fdc153061d61c0e0c`,
which matched the existing `origin/master` tracking ref. The supplied branch was already checked out.

## Design decisions

- [Version 1](../../docs/design/dao.nao.wgpu.flat-codec.md) uses a 16-byte batch header,
  per-command lengths, packed little-endian fields, positional layouts and closed ordinals.
  The limits are 128 MiB and 4,096 commands per batch, 32 MiB of raw blobs per command,
  and explicit bounds for every collection shape. Blob lengths are checked inside each
  record envelope. The framing is a native transport format. Canonical request identity
  continues to use the existing Jing CBOR form and shares the texture and pass defaults.
- The encoder accepts ordered admitted command maps, emits contiguous host bytes and
  treats write payloads as binary on the wire. The portable decoder produces command maps
  with padded Base64 and split u64 pairs. Both readers return a batch only after consuming
  every record exactly.
- The independent Rust reader uses slice-based parsing and returns plain records. It
  borrows text, blobs and digests from the immutable input. The portable implementation
  uses the shared byte and text primitives and owns its returned values. The wire table
  is shared specification data. The Rust reader has no dependency on the portable implementation.
- Version 1 validates wire structure and canonical representations. WGSL identity,
  conditional command semantics and device-state checks belong to admission and dispatch.
  U2 owns copying at the FFI seam and must complete validation before applying any effect.

## Verification

| Runtime | Focused tests passed | Assertions | Frozen SHA-256 matches |
|---|---:|---:|---:|
| JVM | 8 | 230 | 7/7 |
| ClojureScript on Node | 8 | 230 | 7/7 |
| ClojureDart on Flutter | 8 | Flutter reporter gives test counts | 7/7 |
| Jolt on Chez, pin `45fe5194b` | 8 | 230 | 7/7 |

Each lane ran three new codec tests and five existing command tests. The new tests cover
64 deterministic command and byte round trips, map order, carry and borrow, malformed
batches and exact fixture checksums. The JVM generator emitted the
[seven frozen vectors](../../test/fixtures/postgraphics/v11/p3-u1/SHA256SUMS).
`shasum -a 256 -c SHA256SUMS` verified all seven files.

Rust passed 2 integration tests, checking the five operation kinds and nested values,
the empty and raw-blob batches, four frozen refusals, every strict prefix of the mixed
fixture and a bad operation in its seventh command. The first Rust check found that
its vector selector missed the native pair representation. The corrected reader accepts
that case, including the program's wide minimum binding size. The four declared refusal
classes in the negative fixtures agree between both implementations.

The first Dart run exposed a lazy layout-table iteration error under the ClojureDart
compiler. The shared parser now reduces the rows directly. Node required Java 21 or later
for Closure Compiler and ran with JDK 25. Lint, Rust formatting and Rust Clippy passed.

## Open questions

- U2 needs to pair full-batch decoding with native semantic validation, copy-in and
  context lifecycle tests. This change leaves the existing layout-2 FFI in service.
- U6 owns the timed W2 qualification at 1,000 draws. This run establishes byte agreement
  and refusal behavior. The 2 ms p95 gate remains open.
