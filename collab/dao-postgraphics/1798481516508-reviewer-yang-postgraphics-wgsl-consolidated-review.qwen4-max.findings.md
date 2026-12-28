Completed-GMT: 2026-12-28 18:40:00 GMT
Completed-Local: 2026-12-29 01:40:00 WIB
Coding-Agent: qwen
Session-ID: 037fe63d-9765-4b5f-ac35-e474016b6f08

# R3 Consolidation Review: `docs/design/yang.postgraphics.wgsl.md`

Read the full 485-line consolidated document (Parts I–III). Re-verified every new and carried-over code citation, checked for dropped content and stale references, and confirmed the old documents were removed (`docs/design/yang*.md` glob: only `yang.postgraphics.wgsl.md` remains of the pair; zero `kern-N` / `kernel-front` / old-filename references inside the doc).

## NF-1…NF-8 disposition table

| Finding | Disposition | Evidence in consolidated doc | Code cross-check |
|---|---|---|---|
| **NF-1** wrap-sound intervals | **Closed** | §5.1 item 5 (wrap-aware transfer OR conservative range-drop + refusal of dependent `:read`/`:fold`), item 6 (unified fold-count representation); wgsl-0 gate 1 counterexamples `1u - min(x + 1u, 1u)` and disjoint clamp → `[5,5]` | Verified real: `range-of-call :clamp` (`uast.cljc:516–518`) yields inverted `[5,-10]` for `clamp([-10,-10],5,10)`; `within?` (`uast.cljc:485–489`) accepts inverted intervals → unsound index proof. `count-value:984` vs fold admission `:737–760` divergence real. Codex R2-B1 additions are accurate |
| **NF-2** compute scaffolding | **Closed** | §6.3 rule 3: emitter-owned `@compute` wrapper, 1D workgroups, `gid.x`, bounds guard, disjoint `dst_field[i] = <output>` per `:outputs`; §6.2 `:workgroup-size` required iff compute; `:advect-compute-v1` realization; wgsl-3 gate 1 visual-advect fixture | Matches `compute.cljc:41–100` scaffolding; UAST write-forbiddance respected (two P3 nits below) |
| **NF-3** exact-f32 ownership | **Closed** | §7.1: "Owned **exclusively** by `dao.engine`'s pinned exact interpreter … never duplicated inside `uast/evaluate`"; wgsl-4 gate 2 | `engine.cljc:249` (`advect-step-cpu`), `:362–380` (`select-backend`) verified |
| **NF-4** component-less ctors + AbstractInt | **Closed** | §2.4 `:call` enumerates `:vec2/:vec3/:vec4`; bare-number row mandates `[:i32 n]`/`[:u32 n]` in integer contexts; pilot `[:call :vec4 …]` now legal; wgsl-1 gate 1 fixtures | Covers `draw2d.cljc:58,61,203`, `post.cljc:161–164` (`vec2(0)`, `extent-1` → `[:call [:vec2 :i32] [:i32 0]]`, `[:- :extent [:i32 1]]`) |
| **NF-5** binding order vs legacy layouts | **Closed** | §6.3 rule 2: three versioned `:binding-realization` profiles in `specialization-key`; `:legacy-material-v1` preserves `wgpu.cljc:194–223`; wgsl-3 explicitly migrates `wgpu_test.cljc` formatting/unrolling string assertions, preserving semantic ones | Verified: `wgpu_test.cljc:57–59` exact-WGSL assertion (incl. `5e-1f`), `:100–103` unrolling assertions; `:55` 32-byte digest pin covered by wgsl-3 gate 4 round-trip clause |
| **NF-6** formatter threshold + spacing | **Closed** | §3.4: scientific iff `0<|x|<1e-4` or `|x|>=1e7`; `fn name(p: T) -> R {\n` spacing; wgsl-1 edge floats incl. `0.0031308`, `12.92`, `-0.0` | Threshold reproduces `1e-6`→`1e-6`, `0.0031308`/`12.92`→positional, `-0.0`→`-0.0`; all `srgb_transfer_test.clj:481–509` regex lines preserved |
| **NF-7** cast symmetry + vec-bool grammar | **Closed** | §6.5 cast row: "identical … clamping on **both** CPU … and lowered WGSL"; vec-bool row extends `vector-type?` (`uast.cljc:78–83`) + `primitive-type`; bool refused host-shareable (§2.2, §6.3 rule 2, wgsl-1 gate 2) | WGSL-correct (bool not host-shareable); `uast.cljc:1385–1386` asymmetry addressed |
| **NF-8** fn arity edge + field realization | **Closed** | §2.1: `(>= (count form) 5)` checked before `nth`, empty body valid for `:void`/`nil`; §6.3 rule 2 bare `var<storage, read> field_F: array<T,N>`; new `[:var-decl]` form (§2.3) used by §6.3 rule 6 matrix-if fallback | Matches `wgpu.cljc:209–213`, `compute.cljc:51–54`; `[:var-decl]` cleanly removes the 3-element `[:var]` ambiguity |

## Consolidation integrity

- **Nothing dropped.** All R2 content survives as a superset: governance table (§1.4), ten hardening items (§5.1, was eight), two-stage derivation with `:parent`/`:backend` and software omitting `:wgsl-hash` (§5.2), four identities + lowercase-hex pinning (§6.1), split API (§6.2), all lowering rules (§6.3), color ownership (§6.4), full 8-row parity matrix + integer-div/INT_MIN additions (§6.5), dual profiles (§7.1), layer-safe software extraction (§7.2, `raster` never depends on `yang.*`), derivative deferral (§7.3), four domains + renamed `yin-to-uast` (§7.4), Wave-2 restrictions (§8), merged negative contract (§9), all gates (§10).
- **No stale references.** Slice IDs `wgsl-0..8` consistent in §1.2, §1.3, §4.3, §5.1, §6.5, §7.2, §8, §10; DAG matches the R2 kern/wgsl DAG with `wgsl-4` (software) ∥ `wgsl-5` (draw2d). Internal §-cross-references all resolve.
- **New references accurate.** `composer-flow` = `yang.postgraphics.wgpu.composer-flow` (`composer_flow.cljc:1`, `dao.stream` deps, `submit-display!`/`submit-physics!`) — pipeline diagram correct. Lowercase-hex claim verified: `jing/blake3-bytes` returns hex despite its name (`jing.cljc:141–142`), `world/digest:262–265` → hex, `uast.cljc:1220` ✓; the `wgpu.cljc` byte-vector drift and its round-trip-test requirement are real and correctly specified.
- **Improvements verified sound.** Tree-preserving parenthesization (right-nested equal-precedence FP gets parens; left-nested `a + b - c` stays flat) reproduces every Clenshaw/z-line/return regex in `srgb_transfer_test.clj` while forbidding reassociation. `[:vec :bool n]` expression-only typing is WGSL-correct. The R2-B1 inverted-clamp/`within?` bug is genuine and the prescribed fix (`[5,5]` for disjoint clamp, inverted-interval refusal) is correct.

## New findings

**P3 | docs/design/yang.postgraphics.wgsl.md:§6.5 (`:mod` & integer `:div` row) | integer `:div` truncation parity unpinned**
CPU `apply-primitive :div` (`uast.cljc:1345`) lifts `div-ieee` over host doubles, so i32-typed `7 / 2` evaluates to `3.5` (a fractional value at integer type) while WGSL i32 division truncates to `3`. The preamble promises a signature table "including integer division", but the conformance row pins only `:mod` formulas and zero/`INT_MIN / -1` refusal.
**Fix:** pin integer `:div` to truncation-toward-zero on CPU (matching WGSL) or refuse integer `:div` at admission; add `7/2`, `-7/2`, `INT_MIN/-1` fixtures to wgsl-0 gate 2. Fold into the row before wgsl-0 implementation.

**P3 | docs/design/yang.postgraphics.wgsl.md:§6.3 rule 3 | compute bounds guard hardcodes `params.count`**
Only `:hash/advect` happens to declare a `count` param (`compute.cljc` `Params`). Generic compute kernels need the guard bound resolved from a declared `:params` entry or the output field length.
**Fix:** state that the guard bound is a manifest-pinned declared param (or derived from output length), with a structured refusal when absent.

**P3 | docs/design/yang.postgraphics.wgsl.md:§6.2 vs §6.3 rule 3 | `:workgroup-size [x y z]` vs enforced 1D**
The basis admits 3D sizes while the compute realization enforces `Y = Z = 1`.
**Fix:** state that `lower-wgsl` refuses `y ≠ 1` or `z ≠ 1` for the 1D realization with a structured diagnostic (no silent truncation).

No P0/P1/P2 findings.

## Final engineering sign-off verdict

**APPROVED.** All eight R2 amendments (NF-1…NF-8) are cleanly closed, the Codex R2-B1/R2-B2 additions are verified against real code defects, the consolidation dropped no grammar rule, pilot, parity requirement, or gate, and all new references (`composer-flow`, `yin-to-uast`, `wgsl-0..8`, hex-digest ownership, `wgpu_test.cljc` migration clause) are accurate. The three new P3 items are one-line clarifications, none architecture-affecting.

`docs/design/yang.postgraphics.wgsl.md` is **ready to commit**, and the project may proceed to **`wgsl-0` → `wgsl-1`**. Recommended: fold the integer-`:div` truncation rule (P3-1) into §6.5 before wgsl-0 implementation begins, since wgsl-0 implements that matrix; track P3-2/P3-3 as wgsl-3 exit criteria.
