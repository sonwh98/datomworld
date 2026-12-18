# DaoStar peer-terminal demo findings

## Run

```sh
cd /Users/sto/workspace/datomworld-daostar
tools/daostar-demo/run.sh
```

Open <http://127.0.0.1:8765/> if the default browser does not open. Enter **3** and choose **Add** to go from revision 0 and total 0 to revision 1 and total 3. Choose **Add** again or change the increment. For a server-only launch, use `tools/daostar-demo/run.sh --no-open`.

Both preconditions were present on local master at `acc603a8`. Wave A landed at `6bcaaca6`. Waves B/C and the empty-`:requires` fix were present by `03bc13ff`. The implementation lives under `tools/daostar-demo/`. The only other new deliverable is this findings file.

## Verified behavior

The targeted JVM codec, composer, and standalone test namespaces passed. The standalone suite needed loopback permission for its listener. The JVM loaded the merged entry points and the standalone Mode 1 assembly accepted the first complete loopback HTTP test. A persistent SSE subscriber received the initial projection and then the same revision-1 patch as the POST response. The next action advanced the same subscription to revision 2. Retrying the consumed revision-0 occurrence returned the current projection and caused no extra World revision. The HTTP test sent increments of 3 and 2, producing totals 0 → 3 → 5. Firefox and Chrome UI control were unavailable in this session. The page below is reconstructed from the actual SSE markup.

The counter reducer publishes one scoped `compile-world` value per accepted POST on an append-only `dao.stream`. The GPU and HTML readers separately compute the Merkle address and canonical World digest. The HTML reader consumes the latched selection from the stream and checks it against the closed-plan derivation and custody attempt ID. The render batch and readback-ready envelope both passed encode → decode → encode byte equality. The passive reader advanced from its own earlier offset and observed the same action offsets (2 and 5), plus both World revisions and their correlated frame and readback facts. Wire digests and decoded vertex-upload digests changed on each accepted increment.

The five probes measured an absolute maximum per-channel error of **1/255** on revisions 0, 1, and 2. The probes cover the clear area, rounded edge, card interior, tinted image, and a pixel on visible glyph ink. The oracle selects the brightest glyph pixel deterministically so changes to the counter do not turn the glyph check into a background check. PNG pixels come from the delivered NWGP readback envelope. The demo's fixture software executor implements its shader's textured triangles from decoded buffer and texture uploads. The oracle uses `dao.postgraphics.raster/render-2d!` on the original sibling geometry and textures. Both use the same RGBA8 storage and source-over sink.

### Revision 1 evidence

```text
DaoStar peer counter
Pre-Wave-D · HTML/SSE and headless NWGP custody

  Total 3
  World revision 1
  Frozen attempt 2

  Increment by [3] [Add]
  World address            segment/blake3-e358e845…
  World bytes digest       a4b168d574a5558…
  Frozen selection digest  e02e23fdb919…
  NWGP plan digest         segment/blake3-907035e9151d…
```

The verified run wrote `target/daostar-demo/run-4892532561640124281/` locally. Each run emits PNG, EDN, canonical World CBOR, positional plan bytes, and the NWGP readback envelope. The artifact directory is printed at launch. Below is a downsample of `revision-1.readback.nwgp` where dots are the rounded card, hashes are the glyph, and plus signs are the tinted image.

```text
|   .........................    |
| .............................  |
|..............................  |
|..............................  |
|..............................  |
|.....####.....................  |
|.........#....................  |
|......###.....................  |
|.........#....................  |
|.....####.....................  |
|..................+++++++++...  |
|..................+++++++++...  |
|..................+++++++++...  |
| .............................  |
|  ...........................   |
|                                |
```

## API gaps for the Wave D brief

- **Execute and correlate native readbacks.** `dao.nao.wgpu.mock` settles lifecycle events and claims. A submitted or completed mock batch produces no rendered bytes or `:readback-ready` delivery. Wave D needs an adapter that executes the decoded positional batch, maps the staging buffer, and returns a correlated `:readback-ready` or `:readback-error` fact with the negotiated format and row pitch. Preserve the separate retirement and delivery conditions for releasing the staging lease. The demo supplies this delivery locally after the mock completes.
- **Sequence allocation, frame submission, and readback.** A frame containing `:buffer` or `:texture` definitions failed schema validation. These must be admitted as standalone allocations. `composer/link` also refuses standalone `:readback`. Reading the now-versioned offscreen texture initially failed custody with missing revision claims. Wave D needs lifecycle wiring that registers the allocation revisions, tracks frame completion, constructs the readback with the committed source revision, and supplies the staging buffer. Frame proof data travels alongside NWGP bytes.
- **Supply real surface and scheduling evidence.** Cadence selection required a surface, pinned observation and tracking, telemetry, and a grant. A surface-bearing NWGP frame also requires a pass to use the current surface before `:present`. The headless fixture uses a mock surface and a clear-only current-surface pass alongside the offscreen draw. The mock configuration emitted its acknowledgement with no additional observable `:surface-ready` update because its milestone was already set. Wave D needs to connect surface/configuration state, capability and generation changes, presenter credit, and actual browser handoff evidence. An explicit offscreen-only scheduling mode would remove the synthetic surface for this kind of test.
- **Bind scoped World lowerers to concrete assets and profiles.** `catalog/replay` accepts injected lowerers and a local closure. The merged catalog does not supply a complete rounded-shape, paragraph, and image adapter from Wave A's scoped nodes. For the fixture, the demo translates the rounded rectangle to a path, calls the text sibling with the embedded atlas, and creates the image placeholder quad. Wave D needs a pinned contributor closure and adapters for scoped transforms, text shaping and atlas selection, and image resolution. Styled rounded rectangles required compiler capabilities at version 6 even though the visual World itself carries no renderer version.
- **Carry content identity through the scoped-to-cadence adapter.** Wave A emits a logical `:dao.postgraphics/world` scope used in child references. Merkleization returns a separate revision-specific address. Catalog replay conflates the root field with the selection's `:world-addr`. The demo deterministically re-scopes the GPU projection to the Merkle address for replay and retains the canonical scoped World in the stream and artifacts. Wave D needs a shared convention for carrying the content address alongside the scoped value or a projection interface that accepts both.
- **Keep the source error on rejected plans.** The initial inline-allocation refusal reached the owner as `[:fault :invalid]` from the composer. The underlying schema error was only visible when inspecting the linker exception. Wave D wiring needs diagnostic evidence with the phase, attempt, and originating validation reason so a failed admission can be diagnosed at the terminal boundary.

## Limits and handoff

- **Live WebGPU tab and GPU-rendered pixel parity** are Wave D work. This slice verifies mock custody, byte identity, and a software comparison for a fixture shader. It makes no hardware pixel, display, latency, or runtime-conformance claim.
- **XR** belongs to P3. This fixture has one synthetic view and exercises no XR runtime.
- **Scoped HTML projection** belongs to future work. The HTML reader projects the counter's semantic text from a scoped World through a local template. The form is demo markup. Mode 1 uses a per-lineage VM to relay POST signals to the one application reducer. The verified live push covers the subscribing browser lineage.
- **General shader and resource replay** exceeds the fixture executor. The positional frame artifact relies on the preceding standalone allocations in the run. The fixture uses one textured blend pipeline and three draws.
- **Orchestrator handoff** is this findings file. The Wave D requirements above await orchestrator review. No sign-off is recorded.
