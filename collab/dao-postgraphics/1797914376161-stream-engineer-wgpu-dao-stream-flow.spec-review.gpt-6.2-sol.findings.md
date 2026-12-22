Completed-GMT: 2026-12-22 05:39:53 GMT
Completed-Local: 2026-12-22 12:39:53 +0700
Coding-Agent: codex
Model: gpt-6.2-sol

# DISPATCH-WITH-AMENDMENTS

The two-file migration is viable. The brief confuses clean stream exhaustion with a valid generation, omits the input settlement protocol, and specifies a backpressure fixture that would fault. Amend before dispatch. Keep flow payload-agnostic.

## 1. Preserve the generation verdict separately from stream settlement

**Blocking.** In wgpu.cljc:254–291 only `:seal` buffers. `:complete` already publishes immediately. The old driver also faults an unsealed end with `:premature-end`, including empty input. The proposed zero-output assertion drops that fault requirement from stage_test.cljc:53–68 and conflicts with “Do NOT weaken” and dao.postgraphics.v11.md §5.0.

Flow invokes the reducer only on a successful read. Given clean input settlement and exhaustion, the stage ends even if its state has no `:sealed`. Both empty outputs can settle `:complete` (flow.cljc:805–848, 907–908, 958–1002). There is no reducer completion callback. Without settlement evidence, physical end can instead leave the port waiting.

**Amend finite-tail and the runner contract.** Require the WGPU caller-facing result to report `:premature-end` for cleanly settled empty or member-only input with no sealed generation. Derive this from completed output evidence and absent expected records, or ended reducer state, without intercepting physical EOF. Assert zero records on both ports and distinguish the application fault from clean empty stream dispositions. If the requirement is specifically *flow-level partial* for missing seal, the proposed reducer alone cannot deliver it. Specify an explicit in-band finalization event or upstream fault evidence before dispatch in that case.

**Publication changes observably.** Omitting `::flow/halt` keeps the stage consuming once all pending writes succeed. A trailing item reaches the sealed check, the throw becomes `::flow/callable-exception`, and the stage becomes `:faulted`. With functioning lifecycle and local outputs, both settle `:partial` with `::flow/reason :producer-fault` (flow.cljc:722–739, 776–781, 815–825, 878–905, 981–1024). No rollback occurs. The artifact and even an OK diagnostic can already be visible. A blocked diagnostic delays detection of the trailing item.

**Amend the commitment rule.** Treat both records as provisional. Require exactly one expected pair for this run and complete dispositions for both corresponding output streams, matched by `::flow/stream` and `:dao.stream/identity`, with tail coverage. Never commit on the input's complete record, a single output, or an OK diagnostic. Test the consumer decision on valid, pending, partial and empty runs. Replace the two obsolete no-visibility assertions explicitly. For trailing seal/member assert one provisional pair, both partial and zero commits. Cover trailing `:complete` and a tail after self-contained `:complete` too. For open input assert one pair, stable across steps, no output settlement until writer settlement, then one commit. Document this change in the planned §5.0 follow-up.

## 2. Specify a bootable topology and real termination protocol

**Blocking.** Replace “close input and advance” with the following wiring. See flow.cljc:55–109, 223–237, 289–307, 401–448, 535–580, 597–698, 934–956 and test/dao/stream/flow_test.cljc:13–109. This matches dao.stream.flow.md:312–335, 386–400.

- Normalize a `{::flow/version 1 :streams ... :interpreters [...]}` surface with `(list '-> ...)`. Wrap declarations and references in `dao.stream.literal/stream-literal`. Use `::flow/retention :complete` on the surface input declaration. Bare `:retention` belongs to IR. Stage `:gap-policy :halt` is valid and implied here. A port override uses `::flow/gap-policy`.
- Use one created memory-log `::flow/boundary :ingress` and two created `:egress` logs. Declare an ordered vector of tagged output references with explicit `::flow/ref` and `::flow/port` for artifact then diagnostic. Defaults are `:out-0` and `:out-1`. Publication follows port declaration order. The old bare writer doubles and reader-only gap double cannot boot unchanged. Wrap actual logs for fault injection, preserving descriptors, reading, writing and closure as applicable.
- Check normalize and boot outcomes. Pass `:ir` to `flow/boot!` with qualified stage symbol to callable `:fns`, capable `:transports`, a distinct complete-retention `:lifecycle` log, and `:boundary-writers {input-id {:settlement-stream settlement-log}}`. Expose runtime, boundary handles, lifecycle and an explicit finish operation. The ingress writer has no close method (flow.cljc:474–491). Stop appends and signal the separate settlement log with `{::flow/stream input-id :dao.stream/identity (:dao.stream/identity (stream/descriptor writer)) ::flow/writer-settled? true}` for the closable created log. Flow closes the owner. Physical close alone supplies no signal. Signal even for fault fixtures to allow cleanup.
- Thread the returned `:runtime` through bounded `flow/step!` calls, checking diagnostics and actual records. A single turn and `:busy? false` each fail to prove settlement. Bound test loops, especially while full. Drain and close egress readers, then verify `flow/close!` returns `::flow/outcome ::flow/ok`, resuming from returned runtime on `::flow/pending` as necessary. Close host-owned logs separately. Teardown can interrupt work (flow.cljc:1115–1173, 1206–1255).

## 3. Correct the retry and validation acceptance criteria

- **Blocking retry correction.** Return `{:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}`. Bare full from stage_test.cljc:14–21 is terminal under flow.cljc:747–756, unlike yang.stage/step. Count reducer invocations via the host binding. Across at least two failed diagnostic attempts assert stable committed cursor/state, identical pending diagnostic, accepted prefix count one and exactly one artifact. Unblock, verify one invocation per input, ordered baseline parity and both complete settlements. A separate bare-full case should fault with an accepted prefix.
- `:reducer true :result :control`, default value input, two arguments, required `::flow/state`, optional `::flow/emit` and `::flow/halt` are real (flow.cljc:320–358, 701–733). Adapt compile-set's pair vector to a port map of singleton vectors. A raw vector broadcasts every element to every port. Keep halt absent for both completion forms. `:complete` and `:partial` are dispositions, `:producer-fault` is a reason. No invented function names.
- Correct the error list. `:complete` is an item kind. Its empty accumulator, **vector** payload and ≤4096 checks all use `:membership`. Duplicates also use `:membership`, unresolved/cyclic dependencies use `:closure`. Preserve validation order, cumulative canonical bytes including seal, member cap, artifact cap and specialization checks (wgpu.cljc:225–270). Test reasons directly against the reducer because flow discards exception data. Keep all five pre-publication failure fixtures, asserting both ports empty and partial. Add malformed complete and mixed member/complete. Keep the exact packed indices assertion and check mesh and diagnostic values.
- For gap, return a valid successor cursor with `:dao.stream/gap` (dao/stream.cljc:121). Assert oldest anchor requested, no adoption, stage fault outcome `:dao.stream/gap`, no data and both partial. Without a successor even the adopt branch cannot run (flow.cljc:826–855).

## 4. Scope and portability

Two files suffice if the runner API may change as above. Repository source search found stage calls only in stage_test.cljc. catalog.cljc:13,92,95 uses project/address. wgpu_test.cljc and the demo snapshot use other APIs. No existing downstream stage consumer implements the proposed commit gate. Make it explicit in the runner contract and tests.

Keep the array-map ban. The pinned sonwh98 ClojureDart 128b6863 core.cljd lacks that constructor. Use vectors for ordering. Keep specific `:cljd` and `:jolt` branches ahead of overlapping host fallbacks, allow explicit `:cljs` where needed and put `:default` last. No new conditional is inherently required. Flow rejects collection metadata recursively across the surface, including nested pins (flow.cljc:21–35). Programmatic lists are appropriate. Add the configured CLJD lane to verification alongside CLJ, CLJS and Jolt, report unavailable lanes individually, and keep lint/format checks read-only.

Static spec review only. No implementation or tests executed.
