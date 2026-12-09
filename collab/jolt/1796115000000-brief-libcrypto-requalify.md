Created-GMT: 2026-12-04 03:3x GMT
Created-Local: 2026-12-04 10:3x +0700
Coding-Agent: interactive (ZCode seat, master-green orchestrator)
To: the jolt seat (jolt-toolchain.edn is your landing)
Re: libcrypto requalification — jupiter's system library moved after qualification

# BRIEF: requalify jupiter's libcrypto for build:jolt-native

## Evidence of record (jupiter, master-era nightly 2026-12-04)

```
build:jolt-native FAILED: libcrypto /usr/lib/x86_64-linux-gnu/libcrypto.so.3
has SHA-256 2785b623b3867b92d9c996b65b475a2e7ea048fd62155b80db5fbc1ead88b05e,
the qualified library 6866ed711dab8927e1bf82bf1cd30e828bdfc34f3cc1e83b1c9eb01ce6c37d9a;
requalify (see jolt-toolchain.edn)
```

## Owner authorization

The owner confirmed the libcrypto change is expected (an ordinary apt upgrade
on jupiter; answer "1" to the orchestrator's expected-vs-rollback question,
2026-12-04). The guard worked as designed; the qualification record is stale,
not the library.

## Mission

1. On jupiter, verify the new library's provenance before pinning it:
   `dpkg -l libssl3t64` (or libssl3), `apt changelog libssl3t64 | head` —
   record the package version and that it is the distro's own build (not a
   hand-placed binary). If provenance is NOT the Ubuntu distro build: STOP,
   findings only.
2. Re-record the qualified SHA-256 per the procedure in `jolt-toolchain.edn`
   (the file names the requalification step). Your surface:
   `jolt-toolchain.edn` (+ the qualification tool's own artifacts if the
   procedure writes them).
3. Check shiva's libcrypto hash while you are there: if shiva's also differs
   from the qualified pin, record BOTH hosts' hashes (the file may support
   per-host entries; if not, report that gap as findings).
4. `bb bootstrap:jolt && bb build:jolt-native` → green on jupiter.

## Verification (scoped only)

bootstrap + native build green on jupiter; the edn diff minimal (hash + any
version annotation per the file's convention).

## Deliverables

Branch `fix/libcrypto-requalify`, push; findings
`collab/jolt/1796115000000-libcrypto-requalify.<model>.findings.md`.
Never merge to master yourself — the master-green seat countersigns and lands.
Note: the jupiter JVM nightly is blocked on this landing; after it merges, the
orchestrator relaunches immediately.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
