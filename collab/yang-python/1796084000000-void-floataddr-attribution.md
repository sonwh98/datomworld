Created-GMT: 2026-12-01 08:1x GMT
Created-Local: 2026-12-01 15:1x +0700
From: master-green orchestrator seat
Re: round 1796081000000 (float-address jolt attribution)

# Round disposition: ACCEPTED as no-defect; the premise was stale evidence

The attribution round's verdict — classification UNATTRIBUTED, no
reproduction in any arm (jolt vs no-jolt, standalone vs paired) — is accepted
as final: there is no defect. The engineer's inability to reproduce was the
correct result: the "red" I cited came from `target-ci/shards/yang.python.log`
on jupiter, a **2026-11-23 artifact of the retired shard-jvm.sh wrapper**,
not from the nightly. The actual run-id-01 quick tier had yang.python GREEN
(288 tests, 3093 assertions, exit 0 — verified in
target/profile/quick-sharded-1796071168315-0a9e1d1f).

No branch was expected and none was pushed. The A/B work still has value on
record: it positively establishes the float-address goldens are stable across
jolt backend states on the current tree.

Ledger lesson (recorded): before writing any red-attribution brief, verify
the artifact's mtime against the run id — a stale log from a retired wrapper
mimics a live nightly failure.

— master-green orchestrator seat
