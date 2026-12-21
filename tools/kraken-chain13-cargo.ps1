# chain13 Windows cargo leg — kraken.datom.world (D3D12 host)
# Run from an SSH session on kraken (repo at C:\Users\sto\ci\datomworld-d13):
#   powershell -ExecutionPolicy Bypass -File C:\Users\sto\ci\chain13-cargo.ps1
#
# Recipe per the chain12/U4 evidence: native debug layer ACTIVE via the three
# Agility SDK env vars + WGPU_VALIDATION=1 (WGPU_DEBUG only changes shader
# flags; the layer is what validates). WARP (Microsoft Basic Render Driver)
# is this host's adapter.

$ErrorActionPreference = "Continue"
$B = "C:\Users\sto\ci\logs"
$S = "$B\chain13-cargo-summary.txt"
New-Item -ItemType Directory -Force -Path "$B\chain13-cargo" | Out-Null
function Mark($m) { Add-Content -Path $S -Value "$m $((Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ"))" }
Remove-Item "$B\chain13-cargo.done" -ErrorAction SilentlyContinue

$WANT = (git ls-remote https://github.com/sonwh98/datomworld.git refs/heads/master | Select-Object -First 1).Split("`t")[0]
$CL = "C:\Users\sto\ci\datomworld-d13"
if (-not (Test-Path $CL)) { git clone -q https://github.com/sonwh98/datomworld.git $CL }
Set-Location $CL
git fetch -q origin
git checkout -q --detach $WANT
$GOT = git rev-parse HEAD
if ($GOT -ne $WANT) { Mark "d13 FATAL-TIP got=$($GOT.Substring(0,9)) want=$($WANT.Substring(0,9))"; exit 7 }
Mark "d13 start tip=$($GOT.Substring(0,9)) VERIFIED"

# Debug-layer recipe (U4 evidence): stage Agility SDK DLLs + env
$scratch = "C:\Users\sto\ci\d3d12-debuglayer"
if (Test-Path "$scratch\D3D12") {
  Copy-Item "$scratch\D3D12\D3D12Core.dll" .\D3D12\ -Force -ErrorAction SilentlyContinue
  Copy-Item "$scratch\D3D12\d3d12SDKLayers.dll" .\D3D12\ -Force -ErrorAction SilentlyContinue
}
$env:WGPU_DX12_AGILITY_SDK_PATH = (Resolve-Path .\D3D12).Path
$env:WGPU_DX12_AGILITY_SDK_VERSION = "1"
$env:WGPU_VALIDATION = "1"

Mark "d13 cargo START (WARP, debug layer env active)"
$env:PATH = "$env:USERPROFILE\.cargo\bin;" + $env:PATH
cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic 2>&1 |
  Tee-Object -FilePath "$B\chain13-cargo\cargo.log"
Mark "d13.cargo_rc=$LASTEXITCODE"
New-Item -ItemType File -Force -Path "$B\chain13-cargo.done" | Out-Null
Mark "d13 COMPLETE"
