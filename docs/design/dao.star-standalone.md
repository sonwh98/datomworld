# dao.star Standalone (`yang.html` Mode 1): Multi-Worker Composition & Single-Binary Jolt Packaging

Status: Proposed (peer-view alignment note added 2026-12-21).

Subordinate to [`datom.world.md`](./datom.world.md), [`yang.html.md`](./yang.html.md) (superseding the HTML-only framing in [`dao.star.md`](./dao.star.md)), [`dao.stream.http.md`](./dao.stream.http.md), and [`dao.stream.http.server.md`](./dao.stream.http.server.md).

## Overview

`dao.star-standalone` specifies how to compose and package a standalone `dao.star` application attached to the [`yang.html`](./yang.html.md) Mode 1 HTML/SSE peer view over the portable HTTP/1.1 + SSE server defined in [`dao.stream.http.server.md`](./dao.stream.http.server.md), with a single-binary Jolt (Chez Scheme) executable target requiring **zero external runtime dependencies** (no JVM, no Node.js, no V8, no libuv, no third-party C HTTP parser, and no external asset directories).

All HTTP/1.1 wire parsing (`dao.stream.http.wire`), cross-host raw-TCP effect edges (`dao.stream.http.{jolt,nio,node,dart}`), backpressure, and response framing are owned by [`dao.stream.http.server.md`](./dao.stream.http.server.md). This document owns the **`yang.html` / `dao.star` Mode 1** HTTP wire profile, multi-incarnation composition, and Jolt single-binary + Universal AST packaging.

---

## `dao.star` Wire Profile

When wiring `dao.stream.http.wire` for a `dao.star` Mode 1 application:
- Restrict `:allowed-methods` to `GET`, `POST`, and `DELETE` (`501` for other methods). HEAD health checks and OPTIONS preflight therefore receive `501`.
- Serve one-shot HTML/text responses (e.g., `/` begin document, edge rejections) and long-lived SSE responses (`Content-Type: text/event-stream`, chunked streaming writes, clean close/reclaim).
- Only the `dao.star` responder emits SSE keep-alive comments (`: ...`), never the HTTP host edge.

---

## Single-owner Mode 1 profile

Single-owner hosts (Node.js, single-worker JVM/Dart/Jolt) wire `dao.stream.http`, the router, judges, and session drivers with direct stream handles. One owner serializes classification, consumption, and ticks.

## Multi-worker Mode 1 profile (Proposed)

This profile additionally requires the server’s per-owner readiness and mailbox APIs.

- **Per-worker boundary incarnation**: Each I/O worker owns its connections, `dao.stream.http.wire` state, buffers, `dao.stream.http` boundary incarnation, ingress, egress, and exchange judge (`dao.stream.http.server.md`, *Listener, Worker & Non-Blocking I/O Model*). Each worker steps only its own egress and reconciles its exchange judge against its own inventory.
- **Single composition owner**: One composition owner serializes the router, lineage judge, `session-facts`, and single driver per lineage. A newly dialed action can land on any worker; additional workers scale socket processing and wire parsing while preserving single-writer Mode 1 linearization.
- **Endpoint binding & renewal routing**: At assembly, bind programs, projections, and one endpoint per incarnation (ingress cursor, exchange-grant source, holder identity, and egress writer). Every emit site appends effects for `[inc n]` to the egress writer bound to `inc`, including one-shot replies and patches. The router consumes each ingress in source order; the routed position on the session medium is the order across incarnations. Bind each subscription holder to its endpoint when the exchange is known, so even lease-ID-only renewals return to the originating worker's egress medium.
- **Ingress-gap reconciliation**: Across owners, the host-edge mailbox carries immutable batches in source order (`dao.stream.http.server.md`). On ingress loss for an incarnation, reconcile that incarnation's exchange-to-target entries against an authoritative inventory snapshot ordered with its ingress cursor, removing absent entries and retiring all entries on incarnation end or transport error. On either terminal, drivers forget the incarnation’s subscriptions and the listener removes the worker from rotation, stopping when none remain. Drivers observing a gap apply the parent `dao.star.md` session-wide forgetting rule.
- **Turn budgets, yields & classification freshness**: Round-robin runnable workers and sessions under per-turn byte, event, and step budgets. Require budgeted cooperative `yin.vm` resume as a prerequisite: a budget yield stages the running VM, mints no successor, appends no fact, and answers nothing until the program parks. Retain ingress batches, router phase, and cursors across yields. The assembly constructor supplies direct `session-facts` and `lineage-lease` handles with a `:co-located?` declaration on all hosts and an additional reflection instance check on JVM and Jolt. Before classification, recheck both direct cursors to `blocked` in the same owner turn, including facts appended during a yield. Immediately before consumption, the driver rechecks the current occurrence. Successful successor fact append publishes the transition before its token is exposed. Apply the parent Mode 1 rules for stale tokens, terminal events, and gaps.

---

## Single-Binary Packaging (Jolt Target)

On Jolt, the target deliverable is a single executable binary:
- `jolt build` statically links the Jolt C runtime and socket primitives into the application executable with zero third-party HTTP parser libraries.
- The Chez Scheme boot files, `dao.stream`, `dao.stream.http`, `dao.stream.http.wire`, `dao.stream.http.jolt`, `dao.star`, and the application's `yin.vm` / Scheme payload are embedded into the binary using embedded boot data and Jolt embedded roots for compiled code and resources, with no external `petite.boot`.
- **Zero external runtime dependencies**: Running the binary requires no JVM, no Node.js, no third-party shared libraries, and no external asset directories.

For each Jolt target (macOS and Linux), link threaded Chez and retain and register callable Jolt runtime symbols. Resolve boot data, lowered namespaces, and resources from the executable image; only target OS libraries may be dynamically required.

- **Embedded browser assets**: The example's begin projection inlines embedded Datastar into the `/` HTML document (keeping asset serving strictly above `dao.stream.http`).
- **Session history**: `session-facts` uses an append-only complete-history medium for the process lifetime (retention inherits `dao.star.md`'s OD-4 dependency).
- **Universal AST unitarity**: Embed the application's Universal AST datoms as a FASL resource indexed by content address. The linker emits a manifest mapping the lowered program to its AST content address. Runtime lookup reads that entry and opens the corresponding embedded FASL resource so the lowered application's AST remains retrievable at runtime.

---

## Architectural Invariants

In addition to the invariants in [`dao.stream.http.server.md`](./dao.stream.http.server.md), `dao.star-standalone` upholds:
1. **Explicit graphs**: Construct lineage edges only from published predecessor and occurrence facts. Socket affinity, arrival order across sockets, and worker identity imply no lineage relationship.
2. **Unitarity**: Preserve append-only session facts on complete-history media. Reclaiming a descriptor or parked resource leaves its recorded history intact. Package each lowered application with its retrievable Universal AST by address or query. Session-history retention inherits the parent's OD-4 dependency.
3. **No layer collapsing**: `dao.star` routing, embedded Datastar projection, and `yin.vm` execution remain strictly above `dao.stream.http`. Exchange judges sit above in dependency (the core knows no lease; each judge is composition-supplied and stepped by the boundary owner on its own turn). Interpreters append response effects and the owning edge executes them.

---

## Completion Criteria

(Prerequisites: applicable single-owner or multi-worker criteria in [`dao.stream.http.server.md`](./dao.stream.http.server.md) pass.)

1. **Cross-host `dao.star` Mode 1**: A `dao.star` Mode 1 application runs end-to-end over the portable wire core (`dao.stream.http.wire`) in stages, JVM → Jolt → Node → Dart. Gate each stage on loading and running `dao.star.*`, including the Jolt namespace lane and Dart JSON and URL-decoding seams.
2. **Multi-worker linearization & liveness**: On both macOS and Linux Jolt targets, observe distinct worker incarnations for two actions classified current before either is consumed; verify one published successor, one stale response, and correct destinations. Under a backlog larger than one turn, classify a just-published token correctly, service a due tick, and assert no `:ended` fact is emitted after a yielded resume. Exercise cross-owner wakeups, renewal and lapse, terminal loss, and ingress-gap reconciliation while another worker stays healthy. Assert incarnation-correct egress for begin, input patches, and stale replies. Verify terminal cleanup and final-worker shutdown. Check the co-location declaration on every host and reflection rejection on JVM and Jolt.
3. **Single-binary & Universal AST verification**: Relocate each packaged Jolt target binary (macOS and Linux) to an empty working directory without installed Jolt, Chez, sources, or external assets. Parse a request, execute embedded Datastar in a browser, open its subscription, and drive a `yin.vm` transition. Resolve the running program's Universal AST and compare its content address with the build input.
