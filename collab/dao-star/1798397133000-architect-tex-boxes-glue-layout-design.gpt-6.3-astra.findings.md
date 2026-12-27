Completed-GMT: 2026-12-27 18:46:43 GMT
Completed-Local: 2026-12-28 01:46:43 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: pending

# Lead System Architect Ruling — TeX Layout Kernel

**Disposition — Adopt the TeX boxes, glue, and penalties model for `star3-2`.** Retain `BoxConstraints` as the external constraint vocabulary. Replace the proposed standalone baseline-offset mechanism with baseline-first box composition. Make paragraph breaking a separate pure interpretation of the same layout data.

The kernel belongs in `dao.gui.layout`, invoked during Stage 3 by `yang.gui`. Stage 2 remains target-agnostic.

This is a read-only architectural review. No files were modified.

## 1. Architectural boundary

The [Owner-referenced article](public/chp/blog/why-game-engines-are-not-gui-toolkits.blog#L212) provides the right mathematical foundation. Its application must preserve the independent peer architecture ratified in [dao.star.v3.md](docs/design/dao.star.v3.md).

```text
Stage 2                  dao.gui semantic IR
                                  │
                    ┌─────────────┴─────────────┐
                    ▼                           ▼
Stage 3          yang.gui                   yang.html
                    │                           │
             pinned text metrics          validated CSS
                    │                      Flexbox/Grid
             dao.gui.layout                     │
             boxes/glue/penalties                │
                    │                           │
             positioned content                 │
                    ▼                           ▼
          dao.postgraphics World          HTML5/ARIA/SSE
```

Three responsibilities remain distinct.

- **Constraints** determine admissible dimensions.
- **Packing** distributes available space and positions children.
- **Breaking** selects which children belong together on each line.

This separation permits reuse without introducing another widget hierarchy, persistent layout authority, or host service interface.

## 2. Canonical kernel data

Use immutable, flat, tagged tuples in ordered vectors. The following is the proposed internal grammar.

```clojure
;; [:box id width height depth]
[:box :label 84.0 12.0 3.0]

;; [:glue natural stretch stretch-order shrink shrink-order]
[:glue 8.0 4.0 0 2.0 0]
[:glue 0.0 1.0 :fil 0.0 0]

;; [:penalty width cost flagged?]
[:penalty 4.0 50 true]
[:penalty 0.0 :forced false]
[:penalty 0.0 :forbidden false]
```

| Element | Interpretation |
|---|---|
| `:box` | Rigid measured content. Its ID references an immutable contribution or shaped run. |
| `:glue` | Natural extent with independent stretch and shrink coefficients and orders. |
| `:penalty` | Optional break. Its width contributes only when selected, such as a discretionary hyphen. |
| `:forced` | Negative infinity in break selection. |
| `:forbidden` | Positive infinity in break selection. |

Orders are explicitly ranked `0 < :fil < :fill < :filll`. Independent stretch and shrink orders avoid restricting TeX's algebra unnecessarily.

All dimensions and coefficients are finite and nonnegative. Ordinary penalty costs are signed integers. Reject malformed tuples with qualified diagnostics. Never represent infinity using host floating-point infinities.

The ordered vector is the canonical traversal order. IDs need no intrinsic ordering. Shaped runs, source ranges, painting contributions and interaction metadata remain separate immutable data referenced by ID.

These tuples are **derived Stage 3 data**. They require no new datom slots, Stage 2 tags or persistent `dao.space` authority.

### Proposed pure function surface

```clojure
(layout/set-glue totals target)
(layout/hpack items target)
(layout/vpack items target)
(layout/break-lines items widths policy)
(layout/build-index extents)
(layout/update-extent index i extent)
(layout/window index offset height overscan)
```

Preserve the existing `layout/box` constraint-intersection function during migration. Its current meaning is already established. Avoid overloading it with the tuple constructor.

### Packing algorithm

For each axis, accumulate natural extent `N` and four stretch and shrink totals.

1. Resolve the target `T`. An unbounded axis uses natural extent subject to its minimum.
2. Compute `Δ = T − N`.
3. Select stretch for positive `Δ`, shrink for negative `Δ`.
4. Choose the highest order with a positive coefficient sum `S`.
5. Compute `r = |Δ| / S`. For ordinary finite shrink, cap the applied ratio at `1`.
6. Traverse again, applying the selected ratio only to matching glue and accumulating placement offsets.

Boxes contribute `width` horizontally and `height + depth` vertically. Unselected penalties contribute zero.

For ordinary glue, badness is `min(10000, round(100 × |r|³))`. Higher-order adjustment has zero badness. Report insufficient shrink as overfull, unavailable stretch as underfull, and excessive ordinary stretch against a declared tolerance as underfull. Preserve the unresolved extent explicitly.

```clojure
{:extent 320.0
 :natural 280.0
 :glue-set {:direction :stretch :order :fil :ratio 20.0}
 :badness 0
 :residual 0.0
 :placements [...]
 :diagnostics []}
```

**Complexity:** two linear traversals, constant-size aggregate state, and output proportional to item count. Penalty selection precedes packing.

Use pure reductions and `loop/recur` over persistent values. No atoms, volatiles, transients, `array-map`, host objects or dependence on map iteration order inside the kernel.

Use canonical `1e-6` rounding with ties to even, matching `dao.gui.event`. Normalize numeric inputs, use a fixed accumulation order, and round cumulative placement boundaries before deriving adjacent extents. This prevents independently rounded widths from accumulating an artificial gap. Declare and validate a common safe numeric range across all four runtimes.

## 3. Baseline-first composition

For an `hbox` with baseline-aligned children,

\[
W=\sum w_i+\sum g_i,\qquad
H=\max h_i,\qquad D=\max d_i.
\]

The top-relative placement of child `i` is `H − hᵢ`. The external height is `H + D`.

For example, a label with `(12,3)` and an icon with `(16,0)` produce a line with `(16,3)`. The label starts four units below the icon's top. Their baselines coincide.

Adopt these propagation rules.

- Text uses the pinned alphabetic ascent and descent, including its declared leading distribution.
- An atomic non-text rectangle defaults to `(total-height, 0)`.
- Padding adds its top contribution above the baseline and bottom contribution below it.
- A multiline paragraph exposes its first line's baseline. Its remaining lines and spacing contribute to depth.
- A column exposes the first eligible child's translated baseline. An empty container uses its bottom edge.
- A stack exposes the first eligible baseline in semantic child order, independent of paint order.
- Grid rows compute maximum ascent and descent among baseline-participating cells.

Other cross-axis alignments retain their current meanings. Convert top-relative layout offsets to the established Cartesian painting convention at the existing lowering boundary.

**Retire `:baseline-offset` as an independent architectural requirement.** A compatibility projection can derive it from a box's height.

### Width-dependent content

Replace the current expectation of repeated full child layouts with a directed sizing sequence.

```text
intrinsic contributions
        ↓
resolve horizontal allocations
        ↓
break/measure at allocated widths
        ↓
resolve vertical extents and baselines
        ↓
place and emit
```

Intrinsic contributions are summaries such as minimum unbreakable width and preferred width. They must not require producing a speculative paint subtree.

For wrapped content, perform one final constrained paragraph layout per distinct resolved width. Cross-axis stretching should change the containing allocation without repeating paragraph breaking when width is unchanged.

Content bias remains useful as **derived dependency information**. Ordinary wrapped text is width-to-height. Explicitly detect unsupported cyclic dependencies and retain a deterministic diagnostic fallback. The existing v1 three-pass provision must not become the normal wrapping algorithm.

## 4. Primitive lowering and HTML symmetry

| Semantic construct | Stage 3 `yang.gui` | Stage 3 `yang.html` |
|---|---|---|
| `:gui/row` | Horizontal packing | Flex row |
| `:gui/column` | Vertical packing | Flex column |
| `:gui/spacer` | Stage 1 expansion to an empty flexible child, then elastic allocation | Empty flexible element |
| `:gui/wrap` | Greedy partition of child boxes, then horizontal lines in a vertical box | `flex-wrap: wrap` |
| `:gui/grid` | Resolve column tracks, measure cells, resolve row tracks, place cells | CSS Grid |
| `:gui/stack` | Independently constrained boxes with anchor placement and precedence | Positioned container and anchored children |
| `:gap` | Rigid glue | CSS `gap` |
| `:main-align` | Leading, intervening and trailing alignment glue | `justify-content` |
| `:cross-align` | Cross-axis positioning, stretching or baseline composition | `align-items` |
| `BoxConstraints` | Intersect bounds before allocation and clamp the resulting outer box | Validated CSS min/max dimensions |

Preserve `:gui/spacer` as Stage 1 syntax under the existing §2.2 ruling. No new Stage 2 primitive is needed.

For example, `:center` inserts equal elastic glue on both ends, `:space-between` inserts equal intervening glue, and `:space-around` uses edge weights of one and interior weights of two.

### Flex and grid qualification

TeX glue supplies the common allocation arithmetic. CSS-compatible flex and grid also require bound handling.

- Flex grow weights derive from `:grow`.
- Shrink weights derive from `basis × :shrink`.
- Freeze allocations at min/max bounds and redistribute the remaining space among eligible children.
- Resolve flex allocation before main-axis alignment glue consumes remaining slack.
- Resolve `:px`, `:auto`, `:fr` and `[:minmax a b]` track contributions before final cell packing.

Keep bounded allocation separate from the linear packing primitive. A naïve iterative freeze algorithm can be quadratic. Use sorted saturation thresholds for an `O(n log n)` bounded allocator when necessary, with the ordinary unconstrained case remaining linear.

Do not claim that arbitrary CSS Grid track resolution is linear merely because `hpack` is linear.

The interoperability criterion is equal semantic intent, constraints, identity, content and interaction behavior. Browser typography and line breaks may differ.

## 5. Paragraph breaking

### Read-only prose

Use a bounded Knuth–Plass dynamic program over the ordered tuple vector.

Shaping supplies indivisible content boxes, legal whitespace glue and discretionary or mandatory break opportunities. Candidate breaks occur at eligible glue and legal penalties. Discard break-associated whitespace at the appropriate line boundary.

Maintain prefix aggregates for natural widths and glue coefficients by order so evaluating a candidate interval costs constant time.

For each candidate endpoint, retain the best predecessor for each fitness class and previous flagged-break state. Score transitions using the packing badness, penalty and adjacency terms.

\[
D=(L+b)^2+
\begin{cases}
p^2 & p\geq0\\
-p^2 & p<0\\
0 & \text{forced}
\end{cases}
+F+A
\]

Here `L` is the line penalty, `F` discourages consecutive flagged breaks, and `A` discourages abrupt fitness changes. A forced break terminates the current segment. Forbidden breaks never enter the candidate set.

Use paragraph-final fill glue to avoid penalizing a short final line. Preserve explicit newlines and empty lines.

**Proposed initial policy**

```clojure
{:algorithm :knuth-plass
 :line-penalty 10
 :flagged-demerit 100
 :fitness-demerit 3000
 :max-active 64
 :max-transitions 65536}
```

Retain equal-score candidates deterministically by line count, predecessor position, fitness class and flagged state. Use a stable traversal order and explicit predecessor links.

The unrestricted problem can require quadratic work. The bounded implementation costs `O(B × K)` candidate evaluation with `B` opportunities and active bound `K`, subject to the transition budget. If the bound removes viable alternatives or the budget is exhausted, mark the result as approximate or fall back deterministically to greedy with a diagnostic. Claim global optimality only for an unpruned search.

Unbreakable overwide content must make progress and produce an overfull diagnostic.

### Editable text

| Content | Default policy |
|---|---|
| Wrapped read-only rich text | Bounded Knuth–Plass |
| Active multiline editor | Incremental greedy |
| Single-line editor | No wrapping, horizontal scrolling |
| General widget `:gui/wrap` | Greedy child partition |

Greedy breaking alone does not guarantee caret stability. A newly typed character can change the fit of a word that previously crossed a line boundary.

For active editing, retain an immutable line map. Freeze completed lines preceding the line containing the earliest affected edit position. Rebreak from that line forward, stopping when unchanged suffix boundaries and shaping dependencies match.

Preserve this prefix during IME preedit as well. Explicit edits to earlier content, changed widths, changed font snapshots and changed shaping dependencies establish new invalidation boundaries.

A read-only optimal reflow may occur on an explicitly declared mode transition. Avoid switching policies on every incidental focus event.

### Host-pinned shaping seam

The current `:shape-text` capability accepts wrapping constraints and returns an already wrapped shape. That gives the provider control over the central decision this kernel must own.

Split the capability conceptually into two operations.

1. **Shape and analyze.** Produce immutable glyph-run metrics, logical scalar ranges, clusters, advances, ascent/descent, legal breaks, discretionary alternatives and caret information.
2. **Realize selected lines.** Preserve the necessary context at break boundaries, apply bidirectional ordering, and produce positioned glyphs and caret geometry consistent with the selected breaks.

HarfBuzz, CoreText or another pinned implementation supplies these facts. Monospace fixtures provide a deterministic reference implementation. `:measure-text` remains the lightweight path for simple rigid text.

Never break inside an indivisible cluster. Context-sensitive scripts require boundary-aware measurements or verified reshaping. Unsupported shaping fidelity must produce an explicit capability refusal.

The kernel consumes plain data. Local pure bindings may operate on an installed immutable font snapshot. Actual host requests and results cross `dao.stream` as effects and correlated facts under the [system ABI](docs/design/datom.world.abi.md#6-effects-out-and-events-in).

### Measurement and painting must agree

This is an important additional integration requirement.

The current World emission in [yang/gui.cljc](src/cljc/yang/gui.cljc#L855) preserves logical spans and wrapping options. The current [World schema](src/cljc/dao/postgraphics/world.cljc#L1878) has no selected-break field.

A layout implementation that measures optimal lines while the renderer independently wraps greedily would produce incorrect paint, hit testing and IME geometry.

Use one immutable, pinned paragraph plan shared by measurement and visual realization. Preserve logical paragraph identity and styled runs. Bind the plan to the paragraph occurrence, resolved width, content, shaping snapshot and breaking policy. Both software and WGPU realization must consume or deterministically reproduce that plan.

Prefer a derived Stage 3 plan associated with World emission. If the World must be independently replayable without that accompanying derivation, admit a minimal semantic line-break representation through the v11 schema process. Keep glue, penalties, glyph atlases and host resources out of Layer 1.

## 6. Virtualization and editing

### Immutable variable-height index

The current [layout/window](src/cljc/dao/gui/layout.cljc#L108) constructs a full prefix vector for function-valued extents. Its binary search is logarithmic, but every query still performs linear construction.

Replace the variable-height path with a balanced persistent tree of bounded chunks storing row counts and subtree extent sums.

| Operation | Required complexity |
|---|---:|
| Exact initial construction from arbitrary extents | `O(N)` |
| Fixed-extent lookup | `O(1)` |
| Offset → row | `O(log N)` |
| Row → prefix offset | `O(log N)` |
| Single measured replacement | `O(log N)` |
| Window enumeration | `O(log N + V + overscan)` |

Seek once, then traverse adjacent chunks. Performing a separate tree lookup per visible row fails the stated enumeration bound.

Thread the index through `cache-in` and `:cache-out`. Store measured `height + depth`, including the applicable row spacing. Keep the exact total of known extents distinct from an estimated total for unseen content.

Before replacement, retain `[stable-row-id intra-row-offset]`. After replacement, reconstruct the scroll offset from the updated prefix and clamp it to valid bounds. Publish the correction as derived data through the existing application-owned state path.

Invalidate by dataset/order revision, row identity and content revision, available width, font/shaping snapshot, style, visibility and managed state. Local changes update individual leaves. Global dependency changes require explicit rebuilding or a declared estimation strategy.

A batch of `M` independent replacements may cost `O(M log N)`. Account for that separately from lookup and realization.

### Editing transaction order

The current [dao.gui.text/replace-range](src/cljc/dao/gui/text.cljc#L24) pushes a snapshot for every changed edit. Replace that behavior with an explicit editing transaction.

```text
routed event
  → proposed edit or navigation
  → DocumentFilter / NavigationFilter
  → accepted canonical transition
  → undo-group update
  → paragraph invalidation
  → layout and caret geometry
```

- `DocumentFilter` accepts, rejects or transforms a proposed replacement before commitment.
- `NavigationFilter` accepts or adjusts proposed anchor/focus changes, including pointer selection and keyboard movement.
- Coalesce adjacent same-direction insertions or deletions. Preserve the earliest undo snapshot.
- Close groups on paste, cut, newline, explicit selection movement, replacement of a selection, deletion-direction reversal, composition commit, undo/redo and focus loss.
- IME preedit remains provisional. A successful composition commit creates one history entry.
- Preserve clipboard origin on the returned commit event so paste cannot accidentally merge into typing.
- Rejected edits leave committed text, selection and undo/redo history unchanged.

Retain Unicode scalar offsets as the editor's canonical logical coordinates. Derive cluster-safe navigation and bidirectional caret positions from the shaping facts.

Filters are declarative policies or admitted pure definitions. No host callback enters editor state.

## 7. Surgical specification amendments

| Location | Amendment |
|---|---|
| `dao.star.v3.md` §2.2 | Clarify `:gui/spacer` expansion into an empty flexible canonical child. |
| §2.3 Layout & structure | Retain existing semantic primitives and `BoxConstraints`. Explicitly identify packing tuples, selected break plans and measured baselines as downstream derivations. |
| §2.3 Text editing | Retain both filters and specify transaction ordering, composition and undo-group boundaries. |
| §2.4 Layout & Virtualization | Replace the `:content-bias` plus `:baseline-offset` paragraph with baseline-first packing, width-dependent sizing, paragraph policy and pinned realization. Preserve the existing virtualization complexity qualifications. |
| §3 Negative Contract | Add a row excluding TeX tuples, glue orders, penalty costs, measured glyph runs and peer-specific line plans from Stage 2. |
| §5 `star3-2` | Replace the existing deliverable and three gates with the scope and gates below. |
| `dao.gui.v2.md` §3.1 | Make this the normative home of the internal tuple grammar, packing rules, baseline propagation and primitive lowering. |
| §3.2–3.3 | Specify immutable extent-index lifecycle, replacement, anchor correction and cache dependencies. |
| §4 | Replace provider-owned wrapping with pinned shaping facts, pure break selection, consistent realization and editing policy. |

`yang.html.md` already contains the correct independent Flexbox/Grid mapping. No architectural rewrite is required there. Add a parity fixture and an explicit exclusion of visual packing dependencies.

Leave the historical v1 document intact except for a supersession pointer if needed.

## 8. Revised `star3-2`

**Proposed deliverable**

> Pure `.cljc` boxes/glue/penalties layout kernel, baseline-first flex/grid and wrapped-content sizing, bounded Knuth–Plass prose breaking and incremental greedy editing, pinned shaping-to-presentation agreement, immutable logarithmic variable-height virtualization, and transactional `dao.gui.text` coalescing with declarative `DocumentFilter` and `NavigationFilter`.

Implement in dependency order.

| Subslice | Work |
|---|---|
| `star3-2a` | Tuple validation, glue arithmetic, hbox/vbox packing, deterministic diagnostics |
| `star3-2b` | Primitive lowering, bounded allocation, baseline propagation and width-dependent measurement |
| `star3-2c` | Shaping facts, paragraph breaking, selected-line realization and caret geometry |
| `star3-2d` | Immutable extent index and virtualized window integration |
| `star3-2e` | Editing transactions, filters, coalescing and incremental greedy reflow |
| `star3-2f` | Cross-runtime replay, peer parity and benchmark evidence |

These are implementation subdivisions of the existing slice. They do not renumber `star3-3` through `star3-5`.

### Falsifiable acceptance gates

**G1 — Packing arithmetic.** A 100-unit natural line containing stretch weights `1:3` packed to 140 assigns `10:30` additional units. Higher-order glue suppresses lower-order adjustment. Insufficient finite shrink reports the exact residual. Empty, rigid, unbounded, forced and forbidden fixtures terminate deterministically. Instrumented packing work grows linearly.

**G2 — Baselines and wrapping.** Mixed `(12,3)` and `(16,0)` boxes produce `(16,3)`. Nested padding, buttons, icons, multiline rich text and grid rows preserve baseline equations within `1e-6`. Instrumentation confirms one final paragraph layout per resolved width for ordinary row/grid fixtures.

**G3 — Optimal breaking.** For small generated paragraphs, an exhaustive legal-break oracle agrees with the unpruned DP's minimum demerits and deterministic tie-break. Include a fixture where greedy is strictly worse, discretionary hyphens, consecutive flagged penalties, mandatory newlines and overwide words. Adversarial long input respects explicit work budgets and reports fallback.

**G4 — Text realization.** Under an identical pinned shaping snapshot, layout, painted line boundaries, caret rectangles, selection rectangles and IME geometry agree. Include mixed-direction text, combining marks, ligatures and emoji ZWJ sequences. Both visual realization branches must honor the same selected breaks or explicitly refuse unsupported coverage.

**G5 — Editing.** Typing a word creates one undo entry. Every declared boundary separates groups. A numeric filter rejects non-digits before commitment. A navigation filter prevents entry into a protected range. IME preedit creates no undo entry and composition commit creates one. Appending text or updating preedit leaves frozen preceding lines unchanged under stable constraints and shaping dependencies.

**G6 — Virtualization.** A 100,000-row variable-height table performs one explicit cold construction. Warm scroll queries make zero full-dataset extent scans. Instrumented lookup and single replacement grow logarithmically. Only visible and overscan rows are rendered. Random replacements agree with a naïve prefix oracle and preserve the selected anchor, including replacements above the viewport.

Retain the existing `<1 ms` target as a **pinned benchmark gate**. Publish hardware, runtime, build mode, warm-up, dataset, visible rows, overscan, measured operations, percentile, iteration count and invalidation costs. Separate index-only timing from full measurement and realization timing. No performance claim is established by this review.

**G7 — Boundary and portability.** Replay common fixtures across CLJ, CLJS, CLJD and Jolt with canonical `1e-6` rounding. Audit kernel purity and absence of `array-map`. Verify unchanged Stage 2 semantic inputs lower independently to visual and HTML peers, with zero TeX-specific Stage 2 fields and zero HTML dependency on graphical realization.

## 9. Owner ratification

The Owner's instruction already establishes the direction. Two decisions merit explicit ratification before the corresponding implementation work.

1. **Paragraph-plan custody.** Approve the proposed shared derived Stage 3 line plan, or authorize a minimal v11 World schema extension if independently replayable World content requires it. This affects an inherited specialist contract.
2. **Bounded optimality.** Approve bounded Knuth–Plass with observable deterministic fallback as the production guarantee. The proposed numerical budgets are initial tuning values subject to fixture and benchmark evidence.

Neither decision blocks starting the pure packing kernel, baseline algebra, extent index or editing transactions.

**Final recommendation:** adopt the redesign and amend the specification before implementing `star3-2`. The central architectural gain is that a shaped glyph, a button, a nested row and a wrapped paragraph all participate in the same measured box algebra, while semantic UI authority and independent peer lowering remain intact.
