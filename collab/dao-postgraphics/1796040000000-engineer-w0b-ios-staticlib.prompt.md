Created-GMT: 2026-12-01 04:05:00 GMT
Created-Local: 2026-12-01 11:05 +07
Coding-Agent: agy (on jupiter)
Session-ID: pending (capture conversation_id)
# Task: W0b iOS leg, stage 1 — staticlib cross-build + machine-type pin + symbol audit

Role: Rust/Scheme build engineer (Linux host; NO Apple hardware attached — the on-device
probe is explicitly OUT of scope, a later stage runs it)

## Working directory
~/ci/datomworld on this host — update it to origin/master first (git fetch + checkout the
master SHA; report it). mise resolves bb/clojure (`zsh -ilc` or `bash -lc` with
~/.local/bin on PATH).

## Spec
docs/design/dao.postgraphics.wgpu.md — §7.4 (iOS static `Sforeign_symbol` path), §8.1
(iOS platform row), §8.2 (threading & blocking-FFI GC constraint), §9 W0b iOS bullets,
§10.1 (the two open iOS risks this stage retires or bounds). Read them first.

## Scope (stage 1 of the W0b iOS leg)
1. **Toolchain**: install a Rust toolchain with the `aarch64-apple-ios` target on this
   host (rustup; use mise if the repo's mise.toml supports it — otherwise plain rustup
   into $HOME). Document the exact commands. A `staticlib` needs NO Apple SDK linking —
   that is why this stage works on Linux; say so in the report.
2. **Staticlib build**: `cargo build --release --locked --target aarch64-apple-ios` for
   native/jolt-wgpu (add the target to Cargo.toml ONLY if a target-specific cfg section
   is genuinely required — prefer none; the crate must build as staticlib with zero
   source changes if its cfg discipline is right. If source changes ARE needed, keep them
   minimal and justified in the report). Verify the artifact: `file` says current ar
   archive; `llvm-nm` (from any available NDK toolchain binutils, or `nm`) lists the
   exported `jolt_wgpu_*` symbols — assert EXACTLY the frozen 18 (plus the feature-gated
   test-readback symbol in test builds) and no more.
3. **Chez machine-type pin (§10.1 risk 1)**: determine the Chez 10.4.1 interpreter-mode
   machine-type name(s) for iOS arm64 (expect the `tpb64l`/`pb64l` class per §10.1).
   Evidence: the Chez source's machine mapping table (s/cmachine.h / configure) in a
   checkout of ChezScheme v10.4.1 — quote the exact lines. Compare against the pin in
   the design and report CONFIRMED or MISMATCH with evidence.
4. **Sforeign_symbol audit (§7.4)**: enumerate every `defcfn` in the CLJC/Jolt layer that
   must resolve via Sforeign_symbol on iOS, cross-check each against the staticlib's
   exported symbol list from step 2, and produce the registration manifest (name ->
   symbol) that the iOS shell will need. Report any defcfn whose symbol would NOT resolve.
5. **GC-during-blocking-FFI (§8.2)**: stage-1 scope is DESIGN-LEVEL only — cite the
   mechanism and write the falsifiable on-device probe plan (the actual proof runs on
   hardware in a later stage). Do not attempt to run it here.

## Gates (exact outputs in the report)
1. Toolchain + target installed (paste versions).
2. staticlib builds --release --locked for aarch64-apple-ios (paste build tail + `file`).
3. Symbol audit: exported list == frozen 18 (+1 gated) exactly (paste the diff vs the
   allowlist).
4. Machine-type name CONFIRMED/MISMATCH with quoted Chez source lines.
5. Sforeign_symbol manifest complete; zero unresolved defcfn.
6. On-device probe PLAN written (falsifiable steps) — not run.

## Constraints
- Do NOT touch src/cljc/, demo/, tools/earth-moon-app/, deps.edn. native/jolt-wgpu only
  if step 2 truly requires it (minimal, justified). docs/ only your own new
  tools/chez-ios.md (plain-language build doc, no slice codenames — mirror the
  tools/chez-android.md convention).
- FOREGROUND only, explicit timeouts. Commit on the worktree (report SHA); backup diff
  /tmp/w0b-ios.patch. No push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
