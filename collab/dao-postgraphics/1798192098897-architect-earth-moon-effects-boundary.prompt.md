Created-GMT: 2026-12-25 09:48:18 GMT
Created-Local: 2026-12-25 04:48:18 EST
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: architect-earth-moon-effects-boundary

Role: Architect

The user just issued a new architectural requirement on top of the Linux Earth/Moon GUI parity task:
> "the difference between android,ios,windows,mac,linux demo of earth-moon should be isolated in algebraic effects at the host boundary"

Inspect the codebase in `/home/sto/workspace/datomworld-earth-moon-linux-gui` (read-only) to understand:
1. How algebraic effects, handlers, and host boundaries are currently modeled in `datom.world` (`docs/design/datom.world.md`, `src/cljc/yin/`, `src/cljc/dao/`, `src/jolt/dao/`, etc.).
2. All current Earth/Moon demo entrypoints and shared modules:
   - `demo/earth_moon_mac.jolt`
   - `demo/earth_moon_android.jolt`
   - `demo/earth_moon_ios.jolt`
   - `demo/earth_moon_headless.jolt`
   - `src/jolt/datomworld/demo/earth_moon_batch.jolt`
   - `src/cljc/datomworld/demo/earth_moon_runner.cljc`
   - `src/cljc/datomworld/demo/earth_moon_mac.cljc`
   - `src/cljc/datomworld/demo/earth_moon_input.cljc`
   - `src/jolt/dao/sdl3/sdl3.jolt`
   - `tools/earth-moon-*/run.sh` and `bb.edn`
3. Where platform differences (Android, iOS, Windows, macOS, Linux, headless) currently leak into shared or demo code (e.g., `windows?` / `linux?` conditionals in `demo/earth_moon_mac.jolt`, `dao.posix.file` vs Scheme bytevector reads, `tmp-dir`, surface creation/descriptor construction, event polling, resize/teardown, asset loading, etc.).

Deliver a concrete, actionable architectural design:
1. Define the algebraic effect vocabulary / effect signatures at the host boundary (e.g. window/surface lifecycle, asset/file reading, event polling, frame presentation/readback, or whatever minimal effect set fits `datom.world`'s existing algebraic effects / `dao` stream / host-boundary idioms).
2. Specify how the shared Earth/Moon demo core becomes platform-agnostic (zero `windows?`/`linux?`/`mac?`/`android?`/`ios?` branches in the shared demo), and how each of the 5 platforms (`android`, `ios`, `windows`, `mac`, `linux` + `headless`) supplies its own host-boundary handler/interpreter.
3. Recommend whether to do this as a clean follow-up step or integrate into the current `feat/earth-moon-linux-gui` branch, and specify exact file ownership, invariants, and verification criteria (including ensuring we don't regress Android/iOS/Windows/macOS/Linux).
4. Keep the design strictly grounded in what exists in the repository (exact file paths, symbols, effect/stream primitives). Do not invent unverified APIs.
