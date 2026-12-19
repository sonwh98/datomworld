Completed-GMT: 2026-12-19 19:29:27 GMT
Completed-Local: 2026-12-20 02:29:27 +0700
Coding-Agent: codex
Model: gpt-6.2-sol

# P3 U1 codec hardening

All seven review findings were resolved on `feat/p3-u1-codec-decoder`, based on
`8d8d4a6a9`.

1. Rust parses decimal `#<digits>` literals as `Unsigned(u32)` and refuses
   malformed or out-of-range numeric literals.
2. Rust initializes its immutable schema once with `OnceLock`. The mandatory
   Cargo parity test invokes the Clojure CLI and compares all 138 rows of the
   live portable table with Rust's parsed table in row-name order, preserving
   argument and ordinal order within each row. A temporary Rust-only swap of
   the `samples` ordinals failed on that row. The restored parser passed.
3. Portable encode and decode propagate unexpected exceptions while returning
   the six declared refusal classes for malformed input. Invalid UTF-8 and
   unpaired input surrogates still map to `invalid`. JVM tests inject an
   unexpected exception into each path and check that it propagates intact.
4. Both readers bound binding ordinals using `binding-kind`. The parity test
   also checks that binding option rows cover the enum exactly.
5. **Documentation only.** The spec records the portable integral binary64
   conversion through `long` and Rust's `Value::Float(f64)` representation.
6. The portable malformed suite checks all 1,129 strict prefixes of the mixed
   fixture for exactly `{:refusal :truncated}` and covers malformed UTF-8.
7. **Documentation only.** The spec records the wider version 1 vector ID
   string bounds and distinguishes them from scalar string ID admission.
   Vector elements remain subject to the existing UTF-16 and UTF-8 transport
   limits.

## Verification

The focused lanes ran `dao.nao.wgpu.command-test` and
`dao.nao.wgpu.flat-codec-test`. Each lane reproduced all seven golden digests.

| Runtime | Tests passed | Assertions passed | Failures / errors |
|---|---:|---:|---:|
| JVM | 8 | 1,362 | 0 / 0 |
| ClojureScript on Node | 8 | 1,360 | 0 / 0 |
| ClojureDart on Flutter | 8 | 1,360 | 0 / 0 |
| Jolt on Chez, pin `45fe5194b` | 8 | 1,360 | 0 / 0 |

The Flutter JSON report recorded eight successful tests. A temporary assertion
counter in generated Dart measured the assertion total and was removed.

- `cargo test` passed the two golden integration tests and the schema parity test.
- `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, and
  clj-kondo passed. Kondo reported zero errors and warnings.
- `shasum -a 256 -c SHA256SUMS` verified 7/7 fixtures. The fixture directory,
  including `SHA256SUMS`, is byte-identical to `8d8d4a6a9`.
