# Windows x64, VS Developer PowerShell (x64 cl.exe), tar, Cargo, bb, threaded Chez, Jolt
# (build/tools/jolt or JOLT_HOME) and Clojure CLI. No window shim required.
$ErrorActionPreference = 'Stop'
Set-Location "$PSScriptRoot/../.."
$env:WGPU_BACKEND = 'dx12'
$target = 'native/jolt-wgpu/target'
cargo build --manifest-path native/jolt-wgpu/Cargo.toml --target-dir $target --locked --lib --features test-readback
if ($LASTEXITCODE) { throw "wgpu build failed" }
$dll = (Resolve-Path "$target/debug/jolt_wgpu.dll").Path
# The launcher checks LIBRARY, while the batch peer prefers BATCH_LIBRARY.
$env:JOLT_WGPU_LIBRARY = $dll
$env:JOLT_WGPU_BATCH_LIBRARY = $dll
$out = (New-Item -ItemType Directory -Force build/earth-moon-windows).FullName

# The desktop dao.host.hash loader only knows Darwin/Linux. Use the same
# demo-only BLAKE3 provider and toolchain pin as the Android headless scene.
$pin = bb -e '(let [p (get-in (clojure.edn/read-string (slurp (first *command-line-args*))) [:native :blake3])] (println (:version p) (:url p) (:sha256 p) (:archive-name p)))' jolt-toolchain.edn
if ($LASTEXITCODE) { throw "Cannot read BLAKE3 pin" }
$version, $url, $sha, $name = $pin -split ' '
$cache = (New-Item -ItemType Directory -Force build/native/src).FullName
$archive = Join-Path $cache $name
if (!(Test-Path -LiteralPath $archive)) {
    Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile "$archive.tmp"
    if ((Get-FileHash "$archive.tmp").Hash -ne $sha) { throw "Invalid BLAKE3 download" }
    Move-Item "$archive.tmp" $archive
}
if ((Get-FileHash $archive).Hash -ne $sha) { throw "Invalid BLAKE3 archive" }
# Give the wrapper its own object name alongside upstream blake3.c.
Copy-Item tools/earth-moon-mobile/blake3.c "$out/earth_moon_hash.c"
Push-Location $out
try {
    tar.exe -xzf $archive --strip-components 1 "BLAKE3-$version/c"
    if ($LASTEXITCODE) { throw "BLAKE3 extraction failed" }
    cl.exe /nologo /O2 /LD /Feearth_moon_hash.dll /Ic /DBLAKE3_NO_SSE2 /DBLAKE3_NO_SSE41 /DBLAKE3_NO_AVX2 /DBLAKE3_NO_AVX512 `
        earth_moon_hash.c c/blake3.c c/blake3_dispatch.c c/blake3_portable.c /link /EXPORT:earth_moon_blake3_v1
    if ($LASTEXITCODE) { throw "BLAKE3 helper build failed" }
    $env:EARTH_MOON_HASH_LIBRARY = (Resolve-Path earth_moon_hash.dll).Path
} finally {
    Pop-Location
}

bb src/dev/jolt_win_demo.clj tools/earth-moon-mobile/probe.jolt --headless
if ($LASTEXITCODE) { throw "Earth/Moon hash probe failed" }

foreach ($tick in 0,120) {
    $capture = Join-Path $out "earth-moon-gpu-tick$tick.rgba"
    if (Test-Path -LiteralPath $capture) { Remove-Item -LiteralPath $capture }
    bb src/dev/jolt_win_demo.clj demo/earth_moon_headless.jolt render $tick procedural $out build/assets --headless
    if ($LASTEXITCODE) { throw "Batch readback failed for tick $tick" }
}
clojure -Srepro -M:jolt tools/earth-moon-windows/render.clj
if ($LASTEXITCODE) { throw "Earth/Moon failed" }
Get-FileHash build/earth-moon-windows/tick0.png,build/earth-moon-windows/tick120.png | ForEach-Object {
    Write-Output "$($_.Hash)  $($_.Path)"
}
