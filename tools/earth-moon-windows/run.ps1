# Windows x64, PowerShell 5.1. Run from a trusted checkout with Cargo and Clojure CLI.
$ErrorActionPreference = 'Stop'
Set-Location "$PSScriptRoot/../.."
$env:WGPU_BACKEND = 'dx12'
cargo build --manifest-path native/jolt-wgpu/Cargo.toml --locked --lib --features test-readback
if ($LASTEXITCODE) { throw "wgpu build failed" }
$dll = (Resolve-Path native/jolt-wgpu/target/debug/jolt_wgpu.dll).Path
$env:JOLT_WGPU_LIBRARY = $dll
$out = (New-Item -ItemType Directory -Force build/earth-moon-windows).FullName
foreach ($tick in 0,120) {
    bb src/dev/jolt_win_demo.clj demo/earth_moon_headless.jolt render $tick procedural $out build/assets --headless
    if ($LASTEXITCODE) { throw "Batch readback failed for tick $tick" }
}
clojure -M tools/earth-moon-windows/render.clj
if ($LASTEXITCODE) { throw "Earth/Moon failed" }
Get-FileHash build/earth-moon-windows/tick0.png,build/earth-moon-windows/tick120.png | ForEach-Object {
    Write-Output "$($_.Hash)  $($_.Path)"
}
