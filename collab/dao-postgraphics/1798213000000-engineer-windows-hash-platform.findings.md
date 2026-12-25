# Windows Earth/Moon hash resolution

Hold baseline on `fix/windows-hash-platform` from `8306a2937`. Leave unmerged.

## Choice and scope

Option (b). The standard Jolt loader treats every non-Mac OS as Linux.
Windows has no qualified libcrypto entry. The run.ps1 at the requested
base lacked the DLL build present in the earlier sweep commit `8021955c9`.
Reused its pinned MSVC build and classpath alias. The launcher selects the
shared mobile overlay by normalized repo path for Windows Earth/Moon
(windowed and headless) and its probe. It checks EARTH_MOON_HASH_LIBRARY
or the default build output and fails if missing. No automatic fallback.
The general loader, qualification rules, pure session and graphics code
are unchanged. The shared refusal retains its existing mobile wording.

## Local verification on macOS

- JVM via `clojure -M:test` with dao.nao.wgpu.boundary-test and
  datomworld.demo earth-moon-input, earth-moon-mac, earth-moon-session,
  window-resize and windowed-skip tests passed 96 tests, 858 assertions.
  Separate windowed-refusals-test passed 3 tests, 11 assertions.
  Both runs had zero failures and errors.
- `clj -M:clojuredart:cljd compile datomworld.demo.earth-moon-session`
  succeeded with existing dynamic member warnings for runes and length in
  dao/gui/event/text.cljc:38. No Dart sources changed. The launcher runs
  under Babashka and the overlay under Jolt.
- Checked launcher arguments with an echo stand-in. Both demo paths and
  probe received -M:jolt:earth-moon-hash, postgraphics_input kept -M:jolt.
  Missing DLL stopped before Chez. Verified the archive SHA-256 and built
  the same portable wrapper with Clang as a Mach-O library at the default
  DLL path. Actual Chez probe through the launcher printed
  `EARTH_MOON_HASH PASS blake3=abc sha256=refused sign=refused random=refused ws=refused`.
- Metal was unavailable inside the sandbox. Outside it the Windows launcher
  with the local Mac WGPU library and explicit helper path passed both
  procedural readbacks (0 and 120, hemisphere and texture-tint true).
  `clojure -Srepro -M:jolt tools/earth-moon-windows/render.clj` produced
  distinct PNGs. No Windows, MSVC, DX12 or windowed runtime claim.

## Kraken gate for the orchestrator

On sto@kraken.datom.world check out the pushed fix branch in the Windows
checkout. From its root use the established .bat wrapper with the installed
vcvars64.bat path.

```bat
call "<installed VS path>\VC\Auxiliary\Build\vcvars64.bat"
if errorlevel 1 exit /b 1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools\earth-moon-windows\run.ps1
exit /b %ERRORLEVEL%
```

Require exit 0, the exact hash probe PASS above, two EARTH_MOON_READBACK
lines with :pass? true, and distinct tick0.png and tick120.png hashes.
Record both hashes. No Linux .so lookup should occur. The script requests
DX12 and does not assert adapter identity. In an interactive desktop with
the Win32 shim and release WGPU DLL available, also smoke-test
`bb demo:earth-moon-win --frames 5 --auto-close`.
