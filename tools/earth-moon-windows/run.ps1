# Windows x64, PowerShell 5.1. Run from a trusted checkout with Cargo and Clojure CLI.
$ErrorActionPreference = 'Stop'
Set-Location "$PSScriptRoot/../.."
$env:WGPU_BACKEND = 'dx12'
cargo build --manifest-path native/jolt-wgpu/Cargo.toml --locked --lib --features legacy-abi,test-readback
if ($LASTEXITCODE) { throw "wgpu build failed" }
$dll = (Resolve-Path native/jolt-wgpu/target/debug/jolt_wgpu.dll).Path
# Preserve literal EDN quotes through Windows PowerShell's native argument parser.
clojure -Sdeps '{:deps {net.java.dev.jna/jna {:mvn/version \"5.16.0\"}}}' -M tools/earth-moon-windows/render.clj $dll
if ($LASTEXITCODE) { throw "Earth/Moon failed" }
Get-FileHash build/earth-moon-windows/tick0.png,build/earth-moon-windows/tick120.png | ForEach-Object {
    Write-Output "$($_.Hash)  $($_.Path)"
}
