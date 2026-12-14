## Go/No-Go

| VM | Variant | Verdict | Decisive observation |
|---|---|---|---|
| semantic | A, transient map | No-Go | JVM W1 was 1.047× and Dart W3 was 0.940×. |
| semantic | B, dense transient vector | No-Go | Node W4-W2 at 50 instructions was 0.983×, and Node W5 was 0.945×. |
| debruijn.register | Transient registers and call stack | No-Go | Node W5 was 0.983× despite core-workload gains in all three measured runtimes. |
| debruijn.stack | Transient operand and call stacks | No-Go | W5 regressed in all three measured runtimes, reaching 0.753× on JVM and 0.582× on Dart. |

All four production diffs were reverted. The result set has 630 baseline samples and 840 candidate samples on JVM, Node, and Dart. The Jolt VM benchmark was blocked at namespace load.

