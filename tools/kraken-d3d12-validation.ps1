<#
.SYNOPSIS
Runs Kraken D3D12 correctness checks with the native debug layer enabled by default.
.DESCRIPTION
Requires Windows Graphics Tools (Tools.Graphics.DirectX), the x64 Agility SDK
1.621.0 NuGet bin directory, and the Windows SDK x64 DXC directory on Kraken.
The Agility Core and Layers DLLs must come from the same package directory.
Run from an x64 Visual Studio developer shell if building the test runner.

Usage:
  .\tools\kraken-d3d12-validation.ps1 [--validate|--no-validate] SDK_BIN DXC_BIN --replay REPLAY_DIR
  .\tools\kraken-d3d12-validation.ps1 [--validate|--no-validate] SDK_BIN DXC_BIN TEST_EXE [TEST_ARGS...]
The replay mode builds the test-only batch ABI runner and writes REPLAY_DIR\warp.json.
The executable mode stages and runs one prebuilt test executable.
#>
$ErrorActionPreference = 'Stop'
$validate = $true
if ($args.Count -gt 0 -and $args[0] -in '--validate', '--no-validate') {
    $validate = $args[0] -eq '--validate'
    $args = @($args | Select-Object -Skip 1)
}
if ($args.Count -lt 3 -or ($args[2] -eq '--replay' -and $args.Count -ne 4)) {
    throw 'Expected [--validate|--no-validate] SDK_BIN DXC_BIN (--replay REPLAY_DIR | TEST_EXE [TEST_ARGS...]).'
}

$sdkBin = (Resolve-Path -LiteralPath $args[0]).Path
$dxcBin = (Resolve-Path -LiteralPath $args[1]).Path
$mode = $args[2]
$rest = @($args | Select-Object -Skip 3)
$root = Split-Path -Parent $PSScriptRoot
$sdks = [ordered]@{
    'D3D12Core.dll' = '156098a8827828f378fc62d1a148b44cd062429e7dec14f109540f7b5b2048df'
    'd3d12SDKLayers.dll' = 'c88965578df1e99c12beb178c77aee0c0359c85f0f50e506cb08afe12ec10cdd'
}
foreach ($name in $sdks.Keys) {
    if ((Get-FileHash -LiteralPath (Join-Path $sdkBin $name)).Hash -ne $sdks[$name]) {
        throw "$name differs from the verified x64 Agility SDK 1.621.0 package."
    }
}
foreach ($name in 'dxcompiler.dll', 'dxil.dll') {
    if (!(Test-Path -LiteralPath (Join-Path $dxcBin $name) -PathType Leaf)) {
        throw "Missing $name in the Windows SDK DXC directory."
    }
}

function Stage-Agility([string] $exe) {
    $directory = Join-Path (Split-Path -Parent $exe) 'D3D12'
    New-Item -ItemType Directory -Force -Path $directory | Out-Null
    foreach ($name in $sdks.Keys) {
        Copy-Item -LiteralPath (Join-Path $sdkBin $name) -Destination (Join-Path $directory $name) -Force
        if ((Get-FileHash -LiteralPath (Join-Path $directory $name)).Hash -ne $sdks[$name]) {
            throw "Staged $name failed its hash check."
        }
    }
}

$environment = @{
    PATH = "$dxcBin;${env:PATH}"
    WGPU_BACKEND = 'dx12'
    WGPU_DX12_COMPILER = 'dxc'
    WGPU_DX12_AGILITY_SDK_PATH = '.\D3D12\'
    WGPU_DX12_AGILITY_SDK_VERSION = '621'
    WGPU_DX12_AGILITY_SDK_REQUIRE = '1'
    WGPU_VALIDATION = [string][int]$validate
    WGPU_GPU_BASED_VALIDATION = '0'
    JOLT_WGPU_EXPECT_WARP = '1'
    P3_WARP_BATCH = $null
    P3_WARP_READBACK = $null
}
$prior = @{}
$mutex = [System.Threading.Mutex]::new($false, 'Global\datomworld-kraken-warp')
$locked = $false
try {
    try {
        $locked = $mutex.WaitOne()
    } catch [System.Threading.AbandonedMutexException] {
        $locked = $true
    }
    foreach ($name in $environment.Keys) {
        $prior[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        [Environment]::SetEnvironmentVariable($name, $environment[$name], 'Process')
    }
    if ($mode -ne '--replay') {
        $exe = (Resolve-Path -LiteralPath $mode).Path
        Stage-Agility $exe
        & $exe @rest | ForEach-Object { $_ -replace '(test result: .*) finished in .*$', '$1' }
        if ($LASTEXITCODE -ne 0) { throw "D3D12 test executable exited $LASTEXITCODE." }
        return
    }

    $directory = (Resolve-Path -LiteralPath $rest[0]).Path
    $capturePath = Join-Path $directory 'warp.json'
    # Invalidate a previous capture before starting a new run.
    if (Test-Path -LiteralPath $capturePath) { Remove-Item -LiteralPath $capturePath }
    $manifest = Get-Content -Raw -LiteralPath (Join-Path $directory 'manifest.json') | ConvertFrom-Json
    if ($manifest.format -ne 2) { throw 'Unsupported replay manifest.' }

    $crate = Join-Path $root 'native\jolt-wgpu\Cargo.toml'
    $artifacts = & cargo test --quiet --locked --lib --no-run --features test-readback --manifest-path $crate --message-format=json
    if ($LASTEXITCODE -ne 0) { throw 'D3D12 replay runner failed to build.' }
    $executables = @($artifacts | ForEach-Object { $_ | ConvertFrom-Json } |
        Where-Object { $_.reason -eq 'compiler-artifact' -and $_.target.name -eq 'jolt_wgpu' -and $_.profile.test } |
        ForEach-Object { $_.executable })
    if ($executables.Count -ne 1) { throw 'Expected exactly one jolt-wgpu unit test executable.' }
    $exe = $executables[0]
    Stage-Agility $exe

    $scratch = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
    New-Item -ItemType Directory -Path $scratch | Out-Null
    try {
        $batch = Join-Path $scratch 'batch.dwgb'
        $output = Join-Path $scratch 'readback.bin'
        $capture = @(foreach ($workload in $manifest.workloads) {
            Copy-Item -LiteralPath (Join-Path $directory "$($workload.id).dwgb") -Destination $batch -Force
            $digest = (Get-FileHash -LiteralPath $batch).Hash.ToLowerInvariant()
            if ($digest -ne $workload.sha256) { throw "Stream digest mismatch for $($workload.id)." }
            if (Test-Path -LiteralPath $output) { Remove-Item -LiteralPath $output }
            $env:P3_WARP_BATCH = $batch
            $env:P3_WARP_READBACK = $output
            $transcript = & $exe --ignored --exact batch::ffi_tests::warp::replay_batch --test-threads=1 --nocapture
            # libtest emits its own elapsed time. Retain replay diagnostics only.
            $lines = @($transcript | Where-Object { $_ -match 'P3(?:U2_ADAPTER|_WARP_)' })
            $lines | ForEach-Object { Write-Host "warp/$($workload.id) $_" }
            if ($LASTEXITCODE -ne 0) { throw "WARP replay failed for $($workload.id)." }

            $adapterLine = @($lines | Where-Object { $_ -match 'P3U2_ADAPTER ' })
            $queueLine = @($lines | Where-Object { $_ -match 'P3_WARP_INFOQUEUE ' })
            if ($adapterLine.Count -ne 1 -or $queueLine.Count -ne 1) {
                throw "Missing or duplicated WARP evidence for $($workload.id)."
            }
            $infoQueue = ($queueLine[0] -replace '^.*P3_WARP_INFOQUEUE ', '') | ConvertFrom-Json
            $record = [IO.File]::ReadAllBytes($output)
            if ($record.Length -lt 37 -or [BitConverter]::ToUInt64($record, 0) -ne $workload.'readback-request' -or
                $record[8] -ne 1 -or [BitConverter]::ToUInt64($record, 25) -ne 0) {
                throw "Unexpected readback header for $($workload.id)."
            }
            $pitch = [BitConverter]::ToUInt32($record, 9)
            $width = [BitConverter]::ToUInt32($record, 13)
            $height = [BitConverter]::ToUInt32($record, 17)
            $size = [BitConverter]::ToUInt32($record, 21)
            $row = [BitConverter]::ToUInt32($record, 33)
            if ($width -ne $workload.extent[0] -or $height -ne $workload.extent[1] -or $row -ne 4 * $width -or
                $pitch -lt $row -or $size -ne $row * $height -or $record.Length -ne 37 + $size) {
                throw "Unexpected readback extent or pitch for $($workload.id)."
            }
            @{
                id = $workload.id
                extent = @($width, $height)
                adapter = @{ name = ($adapterLine[0] -replace '^.*P3U2_ADAPTER ', ''); backend = 3 }
                host = @{ node = $env:COMPUTERNAME; machine = $env:PROCESSOR_ARCHITECTURE; system = [Environment]::OSVersion.VersionString }
                sha256 = $digest
                pixels = [Convert]::ToBase64String($record, 37, $size)
                'info-queue' = $infoQueue
            }
        })
        $json = ConvertTo-Json -InputObject $capture -Depth 6 -Compress
        [IO.File]::WriteAllText($capturePath, $json)
        Write-Output $capturePath
    } finally {
        Remove-Item -LiteralPath $scratch -Recurse -Force
    }
} finally {
    foreach ($name in $prior.Keys) {
        [Environment]::SetEnvironmentVariable($name, $prior[$name], 'Process')
    }
    if ($locked) { $mutex.ReleaseMutex() }
    $mutex.Dispose()
}
