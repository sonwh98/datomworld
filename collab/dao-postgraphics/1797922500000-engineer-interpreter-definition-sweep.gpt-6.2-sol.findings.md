# Interpreter definition sweep

Branch `feat/interpreter-definition` from `2ab3a6d4d`. The [canonical definition](../../docs/design/dao.stream.flow.v2.md#interpreter) appears once under A9.

## Baseline classification

The unit is a matching line, counted once even with multiple mentions. These are estimates by primary sense using file context and wording, with targeted review of potential conflicts and Jolt references. Category D takes precedence over the other senses.

| Sense                                        | Markdown | Blog | CHP | Total |
|----------------------------------------------|---------:|-----:|----:|------:|
| A. Stages, observers and domain functions     |      606 |  488 |  27 | 1,121 |
| B. Runtime and evaluator references           |       74 |   26 |   1 |   101 |
| C. Contextual, figurative and indirect uses   |      166 |  176 |   4 |   346 |
| D. Potentially conflicting definitions        |        6 |    8 |   0 |    14 |
| Total                                        |      852 |  698 |  32 | 1,582 |

B includes named VMs and comparisons with other engines. No ambiguous Jolt runtime first use surfaced. The Yin VM hosted by Jolt, Chez machine types and GPU effect handlers retain their distinct names. Historical logs and versioned accounts remain intact.

## Changes

- `docs/design/dao.stream.flow.v2.md` distinguishes the function from the stage and preserves automatic wrapping and declared reducers.
- `docs/design/dao.stream.md` links Composition to A9 and assigns cursor ownership to the reader, which in a pipe is Flow.
- `docs/design/dao.postgraphics.v11.md` links the §5.0 lowering entry to A9. Neither AGENTS.md nor datom.world.md has a glossary.
- Under `public/chp/blog/`, `plan9-datomworld.blog` separates delivery from application. `datomworld-as-kernel-os.blog` scopes the process analogy and gives execution to Yin.vm. `structure-vs-interpretation.blog`, `from-hilbert-space-to-godel.blog`, `ast-datom-streams-bytecode-performance.blog` and `many-syntaxes-one-ast.blog` qualify claims about continuations, finite rules, queries and user settings.

## Verification

Summing `grep -ric --include='*.md' --include='*.blog' --include='*.chp' interpreter docs public` gave 1,582 lines before and 1,585 after, both across 204 matching files. Checked the exact text against the brief across 335 files and verified both links. All six edited blogs parsed as EDN. No CHP or code changes. Content diff excluding this report was 9 files, +37/−29, or 55 changed lines excluding the 11 canonical lines. Whitespace check passed.
