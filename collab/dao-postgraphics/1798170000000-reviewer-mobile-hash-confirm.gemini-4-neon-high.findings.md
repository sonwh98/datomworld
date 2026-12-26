Completed-GMT: 2026-12-24 17:57:33 GMT
Completed-Local: 2026-12-25 00:57:33 +07
Coding-Agent: gemini-4-neon-high (agy independent cross-family reviewer, consensus confirm)
Session-ID: 1798170000000-reviewer-mobile-hash-confirm

# Task: Confirm mobile dao.host.hash provisioning (Android + iOS simulator lanes)

Role: Adversarial Code Reviewer and Security Auditor. Read-only. Emulator/simulator
evidence only (owner directive 2026-12-24). Prior engineer report
(1798156000000) treated as untrusted; everything below is repository or
re-execution evidence from the worktree at
/Users/sto/workspace/datomworld-mobile-hash (HEAD 9b09456c2 on 1f74d8f98).

## Verdict: CONFIRMED-FIXED (ready to commit)

All four confirm items substantiate; the item-(a) deviation (canonical hash.jolt
touched) is accounted at P2 below — additive-only, gate semantics verbatim — and
does not block. Honesty holds (emulator/simulator only). No master ops.

## Confirm item 1 — diff verified (+287/−60, exactly the briefed 17 files)

(a) CANONICAL FILE IS TOUCHED — severity note, see finding C-1. The diff modifies
    src/jolt/dao/host/hash.jolt (+7, one additive hunk). It adds a single accessor:

    src/jolt/dao/host/hash.jolt:174-178
    (defn qualified-library
      "The wrapper whose provenance passed above. EVP consumers must obtain
       their path here, even on a classpath with a digest-only host."
      [] library)

    Every refusal line of the provenance gate (hash.jolt:152-171: unqualified
    platform, canonical path, declared-vs-qualified, version, digest,
    min-version) is byte-identical to 1f74d8f98. The gate still runs at
    namespace load before the accessor exists, so a refused load can never
    reach a consumer. No refusal semantics changed. Per the confirm brief, a
    touch changes verdict severity: disposition is P2 (contract deviation,
    additive, strictness-matching) with the record requirement in C-1.

(b) REFUSAL SEMANTICS STRICT — quoted refusal forms:
    Mobile overlay sha256 (tools/earth-moon-mobile/dao/host/hash.jolt:35-37):
        (defn sha256-bytes [_] (qualified-library))
    Mobile overlay gate (tools/earth-moon-mobile/dao/host/hash.jolt:29-32):
        (defn qualified-library []
          (throw (ex-info "jolt-crypto refused: no qualified mobile libcrypto" {})))
    Signing, random, WebSocket crypto are refused at their namespace loads,
    because the canonical consumers now bind the gate path through the same
    accessor: src/jolt/dao/host/sign.jolt:40, src/jolt/dao/posix/random.jolt:19
    (both `(def ^:private library (hash/qualified-library))`) and
    src/jolt/dao/stream/ws/crypto.jolt (same form). On the mobile classpath the
    overlay's accessor throws, so all three fail closed by name, and the probe
    (tools/earth-moon-mobile/probe.jolt:15-21) asserts the exact refusal text
    "no qualified mobile libcrypto" for all four operations. No automatic
    recovery exists; a failed qualification terminates the load.

(c) NO QUALIFICATION PINS CHANGED — jolt-toolchain.edn is absent from the diff;
    worktree clean. :native :libcrypto still qualifies darwin-arm64
    (Homebrew openssl 3.6.3) and linux-x86_64 (OpenSSL 3.0.13) only — no
    android/ios entry was added, and no mobile qualification is claimed.

(d) PINNED BLAKE3 BUILD — tools/earth-moon-mobile/build.sh:18-21 reads the pin
    from the SAME toolchain file the desktop build uses,
    jolt-toolchain.edn :native :blake3 — version 1.8.7, url
    github.com/BLAKE3-team/BLAKE3 archive tag 1.8.7, sha256
    c6782a28842b1c0478524ac06a4f2ede784038ee298d6e2162c0b089c4306a3c,
    archive-name BLAKE3-1.8.7.tar.gz. It extracts only the archive's c/ subtree
    and compiles blake3.c + blake3_dispatch.c + blake3_portable.c with the
    single-entry wrapper tools/earth-moon-mobile/blake3.c exporting
    earth_moon_blake3_v1. I re-verified the cached archive digest against the
    pin: match. The engineer correctly reports the pinned W5-E Jolt tree exports
    no jolt_crypto_blake3; the adapter does not impersonate the layout-4
    libjolt_crypto wrapper (single symbol, distinct name).

## Confirm item 2 — gates re-run by me, emulator myandroid / emulator-5554

Probe (bash tools/earth-moon-android/run.sh --hash-probe):
    EARTH_MOON_HASH PASS blake3=abc sha256=refused sign=refused random=refused ws=refused

Render gate (bb demo:earth-moon-android --tick 4 --frames 6 --auto-close):
    EARTH_MOON_ANDROID frames=6 tick=4 textures=procedural readback=PASS device-pull=ok
    All six EARTH_MOON_READBACK tick4..tick9 lines reproduced byte-for-byte with
    the engineer's figures (tick4 lit 29.120535714285715 76.74107142857143
    129.35491071428572 … tick9 lit 28.18609865470852 76.46636771300449
    130.92600896860986), :pass? true on all six.

Method notes (honest re-execution differences): the emulator was already
running (shared resource, left up per the engineer record). I invoked mise with
MISE_TRUSTED_CONFIG_PATHS because the fix worktree's mise.toml is untrusted in
this shell; it is byte-identical to the main worktree's. My mise Rust toolchain
lacks the aarch64-linux-android std component, so the fresh cargo rebuild in
build.sh cannot run here; I supplied the documented knob ANDROID_WGPU_LIBRARY
pointing at the engineer-built worktree artifact
native/jolt-wgpu/target/aarch64-linux-android/release/libjolt_wgpu.so
(native/jolt-wgpu has zero diff in this commit; the .so is digest-synced by
run.sh to a fresh staging dir each run). The BLAKE3 library itself was
recompiled from HEAD sources by my run. These affect only who compiled the
wgpu .so, not the staged classpath, the overlay, or the on-device render and
readback paths that the gate verifies.

## Confirm item 3 — scope

Branch history between 1f74d8f98 and 9b09456c2 is exactly one commit, 0 merges,
no master ops. Diff is the briefed +287/−60 across 17 files. Files outside the
stated allow-list (tools/earth-moon-mobile + tools/earth-moon-android/run.sh +
tools/earth-moon-ios-app staging + collab findings):
  * src/jolt/dao/host/hash.jolt — see C-1 (additive accessor; justified by the
    "ask the gate for that path" design note in the findings).
  * src/jolt/dao/host/sign.jolt, src/jolt/dao/posix/random.jolt,
    src/jolt/dao/stream/ws/crypto.jolt — justified: they now bind the gate path
    via hash/qualified-library instead of re-deriving os/arch paths
    independently; random.jolt's older resource-path fallback is removed,
    making all three consumers bind exactly the wrapper the gate qualified
    (strictness strengthening, no divergence possible).
  * native/jolt-crypto/probes/random_faults.clj — justified in the findings'
    Desktop-regression section; the probe now injects at dao.posix.random where
    the two native bindings live while still exercising the
    yin.vm.linker.random entry.
  * ios/Native/dao_chez.c and ios/DatomWorld.xcodeproj/project.pbxproj — implied
    ("statically link libearth_moon_hash.a and register earth_moon_blake3_v1
    with Chez") but not enumerated file-by-file; see C-2.
No unexplained files. Worktree clean.

## Confirm item 4 — honesty

Engineer findings line 3: "Branch fix/mobile-hash-provisioning, based on
1f74d8f98. Emulator and simulator only." Section headers name myandroid /
emulator-5554 and the iOS simulator (UDID CE148143-6605-4730-BD87-7245E99776E6,
IOS_RUN PASS simulator=…). No physical-device claim anywhere. Consistent with
the 2026-12-24 directive.

## Findings

C-1 | P2 | src/jolt/dao/host/hash.jolt:174-178 | The confirm contract said the
canonical gate file must not be touched; it is (+7, additive accessor). The
addition is safe on merit — the wrapped private `library` is only reachable
after the line-152-171 gate has passed, refusals are byte-identical, and the
three EVP consumers now bind exactly the gate-qualified wrapper instead of
each re-deriving an os/arch path (a real divergence-elimination). This is a
process-contract deviation, not a correctness or security defect, so severity
is P2 not higher. Disposition: accept, but the record must be explicit. | Record
requirement: a one-line follow-up commit to the engineer findings enumerating
the canonical-file touch and its justification (additive accessor for the
five-call-site sign/random/ws refactor; gate lines 152-171 unchanged). No code
change required.

C-2 | P2 | ios/Native/dao_chez.c:22-24,75;
ios/DatomWorld.xcodeproj/project.pbxproj:256,284 | Both are outside the
allow-list wording ("tools/earth-moon-ios-app staging") and are only implicitly
justified in the findings ("statically link … and register earth_moon_blake3_v1
with Chez"). The changes themselves are sound: dao_chez.c registers
earth_moon_blake3_v1 with Chez and sets EARTH_MOON_HASH_LIBRARY to the running
executable before the runtime boots (same pattern as JOLT_WGPU_LIBRARY); the
pbxproj links build/earth-moon-mobile/ios-sim/libearth_moon_hash.a in both
Debug and Release configs, and a missing archive fails the link loudly
(undefined symbol), never silently. | Extend the same record note as C-1 to
enumerate these two files. No code change required.

C-3 | P3 | tools/earth-moon-mobile/dao/host/hash.jolt:8 | The overlay calls
(ffi/load-library (System/getenv "EARTH_MOON_HASH_LIBRARY")) with no
presence/readability check; an unset variable yields a raw FFI failure rather
than the "jolt-crypto refused" message. Fails closed regardless (namespace load
aborts before any digest; the load-time empty-vector self-test, lines 40-43,
rejects any wrong or substituted library — the expected 32-byte BLAKE3 empty
digest in the source matches the published constant af1349b9f5f9a1a6a0404dea
36dcc9499bcb25c9adc112b7cc9a93cae41f3262). | Optional: wrap the load in a
nil-check that throws the same refusal form. Non-blocking.

C-4 | P3 | src/jolt/dao/host/hash.jolt:1-34 (ns docstring) | The new public
qualified-library fn is not mentioned in the namespace docstring's entry
table, and docs/design/dao.stream.host-boundary.md does not describe the
consumer-side accessor. Minor documentation sync gap. | Add one sentence to
the ns docstring (and optionally to host-boundary.md) describing
qualified-library as the single provenance-trusted wrapper path for EVP
consumers. Non-blocking.

C-5 | P3 (reviewer-scope note, not a code defect) | iOS simulator lane | This
confirm round's item 2 required the probe and the Android render gate only; I
re-ran both. I did NOT re-run the iOS simulator lane (30-frame heartbeat run
takes ~4-7 minutes after an app build), so my iOS disposition rests on static
verification — overlay staging in tools/earth-moon-ios-app/stage.sh
(classpath {:paths ["mobile" "src/jolt" "src/cljc" "src/clj"]} plus the copy
of the overlay), EARTH_MOON_HASH_LIBRARY + Sforeign_symbol registration in
dao_chez.c, archive link in pbxproj/harness.sh — corroborated by the
engineer's simulator-only evidence, which is consistent (two IOS_RUN PASS runs
with distinct pixel stamps). | Optional on request: full simulator re-run.
Non-blocking.

## Prior-report dispositions (engineer 1798156000000)

Root-cause diagnosis (toolchain qualifies only darwin-arm64/linux-x86_64; no
android libjolt_crypto; option-(c) fallback) — CONFIRMED against
jolt-toolchain.edn:317-333 and the overlay. Strict refusal semantics —
CONFIRMED by code and by my on-device probe. Gate PASS lines — CONFIRMED: I
reproduced the probe line and all six readback lines byte-for-byte on the same
emulator. Emulator/simulator-only honesty — CONFIRMED.

## Ready to commit

The change is ready to commit as-is (CONFIRMED-FIXED). Recommended (non-blocking):
extend the record per C-1/C-2 before or immediately after merge; C-3/C-4 are
optional polish.