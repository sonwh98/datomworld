# Earth/Moon mobile hash provisioning · 2026-12-24 GMT

Branch `fix/mobile-hash-provisioning`, based on `1f74d8f98`. Emulator and simulator only.

## Diagnosis

* Blame assigns the platform selector and strict EVP gate to `21357977b`. The resource-root lookup in `332d5a146` still needs a toolchain file. G2's `0f33ed7f8` changed the arity of the Jolt FFI symbol lookup. The symbol itself comes from the loaded project wrapper in `native/jolt-crypto`. The pinned Jolt tree has no implementation of `jolt_crypto_blake3`.
* The installed W5-E Jolt and the extracted Android v0.8.32 release both hash to `b80f434444a5fc68e8ec328668d65b03ffbd449e97bc035e9339f93fd7d96f94` (SHA-256). NDK llvm-nm -D on that executable shows no jolt_crypto exports. The emulator reports `Linux aarch64`, which the desktop selector maps to `linux-arm64`. Neither that key nor Android or iOS has a qualified system OpenSSL entry. The desktop loader opens an explicit build/native wrapper path and checks the real EVP path, version, minimum and file digest. LD_LIBRARY_PATH pointing at w5e-lib cannot qualify a provider. A macOS qualification cannot cover a simulator executable.
* `afba5e6d1` introduced the Android demo. `389d1dcb3` fixed its incremental sync, which still retained removed files. U7 (`2acddd10f`, `bf03eb184`) introduced the batch path. Earth/Moon installs existing WGSL with BLAKE3 and admission checks those bytes again. The shader compiler's SHA-256 freeze is outside this path.
* After hash loading succeeded, Android failed with `error[analyze/no-such-var]: No such var: device/open-gpu!` at `./src/jolt/dao/nao/wgpu.jolt:31:3`. That override was removed in `649c48f58` but survived on the emulator. Clean staging then exposed `Unhandled exception (RuntimeException): foreign-procedure: no entry for "jolt_wgpu_abi_version"`. The launcher now stages a fresh tree and builds the locked test-readback batch library unless ANDROID_WGPU_LIBRARY is supplied. It leaves the shared W5-E WGPU library untouched.

## Decision and limits

Option (c). Only these demo classpaths select the [mobile adapter](../../tools/earth-moon-mobile/README.md). Both compile the portable C implementation from the existing BLAKE3 1.8.7 archive after checking its toolchain SHA-256. Android loads libearth_moon_hash.so by explicit path. The iOS app and harness statically link libearth_moon_hash.a and register earth_moon_blake3_v1 with Chez. Neither artifact impersonates the full layout-4 libjolt_crypto. No pins changed and no mobile libcrypto qualification is claimed.

The default dao.host.hash still refuses at namespace load. The mobile adapter tests the empty BLAKE3 vector at load, refuses SHA-256 and refuses to supply a qualified wrapper path. Signing, POSIX random and WebSocket crypto now ask the gate for that path before binding any symbols. There is no automatic recovery from a failed qualification.

## Android · myandroid / emulator-5554

NDK 28.2.13676358, arm64-v8a, Android API 28 compiler target. Existing W5-E Jolt and runtime libraries, freshly built WGPU and BLAKE3. Procedural assets in this worktree.

```text
bash tools/earth-moon-android/run.sh --hash-probe
EARTH_MOON_HASH PASS blake3=abc sha256=refused sign=refused random=refused ws=refused
bb demo:earth-moon-android --tick 4 --frames 6 --auto-close
EARTH_MOON_READBACK out/earth-moon-gpu-tick4.rgba {:lit [29.120535714285715 76.74107142857143 129.35491071428572], :shadow [0.37037037037037035 1.8888888888888888 16.51851851851852], :hemisphere true, :texture-tint true, :pass? true}
EARTH_MOON_READBACK out/earth-moon-gpu-tick5.rgba {:lit [29.78523489932886 76.92393736017897 128.93512304250558], :shadow [0.39215686274509803 2.019607843137255 16.568627450980394], :hemisphere true, :texture-tint true, :pass? true}
EARTH_MOON_READBACK out/earth-moon-gpu-tick6.rgba {:lit [30.18243243243243 77.12387387387388 129.35135135135135], :shadow [0.39215686274509803 2.0784313725490198 15.470588235294118], :hemisphere true, :texture-tint true, :pass? true}
EARTH_MOON_READBACK out/earth-moon-gpu-tick7.rgba {:lit [30.182844243792324 77.51015801354401 130.54853273137698], :shadow [0.6666666666666666 2.2083333333333335 16.333333333333332], :hemisphere true, :texture-tint true, :pass? true}
EARTH_MOON_READBACK out/earth-moon-gpu-tick8.rgba {:lit [29.672645739910315 76.69955156950672 129.61883408071748], :shadow [0.39215686274509803 2.0784313725490198 15.588235294117647], :hemisphere true, :texture-tint true, :pass? true}
EARTH_MOON_READBACK out/earth-moon-gpu-tick9.rgba {:lit [28.18609865470852 76.46636771300449 130.92600896860986], :shadow [0.7547169811320755 2.2830188679245285 15.773584905660377], :hemisphere true, :texture-tint true, :pass? true}
EARTH_MOON_ANDROID frames=6 tick=4 textures=procedural readback=PASS device-pull=ok
```

All six 1,920,000-byte frame checksums and readback lines matched on a second run. The shared emulator was left running.

## iOS simulator

Used the pinned Jolt checkout (45fe5194), existing Chez and libffi simulator builds and existing arm64 simulator WGPU archive. No bundled AOT cache or RGBA files. Ran `bash tools/earth-moon-ios-app/build.sh` then `bash tools/earth-moon-ios-app/run.sh`. The first run reached the 30-frame heartbeat in 400.0 seconds. Both captures fell within one 30-frame reporting interval, with distinct pixel stamps.

```text
IOS_SCREEN_ORACLE PASS 03-live-first-frames.png extent=1206x2622 colored=881606/3162132 (27.88%) portrait=upright stamp=22d469d0
IOS_SCREEN_ORACLE PASS 04-live-later.png extent=1206x2622 colored=889939/3162132 (28.14%) portrait=upright stamp=2e235ba4
HEARTBEAT first: EARTH_MOON_IOS_FRAME frames=30 seconds=52.436386912907665 camera={:yaw 0.0, :pitch 0.0} skipped=0
IOS_RUN seconds_to_30_frames=400.0
IOS_RUN PASS simulator=CE148143-6605-4730-BD87-7245E99776E6 screenshots=/Users/sto/workspace/datomworld-mobile-hash/build/demo/earth-moon-ios-app
```

Rebuilt and reinstalled after adding the explicit qualified-library refusal. The simulator retained its local Jolt cache.

```text
IOS_APP_BUILD PASS app=/Users/sto/workspace/datomworld-mobile-hash/build/ios-app/DerivedData/Build/Products/Debug-iphonesimulator/DatomWorld.app
IOS_APP_EXEC_PLATFORM  platform IOSSIMULATOR
IOS_APP_EXPORTS jolt_wgpu=8 dao_ios=37
IOS_APP_RUNTIME files=889 boot=2195683 1104134  aot-cache-artifacts=0
IOS_SCREEN_ORACLE PASS 03-live-first-frames.png extent=1206x2622 colored=884286/3162132 (27.96%) portrait=upright stamp=80d0e1e4
IOS_SCREEN_ORACLE PASS 04-live-later.png extent=1206x2622 colored=900957/3162132 (28.49%) portrait=upright stamp=8e7af6cc
HEARTBEAT first: EARTH_MOON_IOS_FRAME frames=30 seconds=51.49141245712862 camera={:yaw 0.0, :pitch 0.0} skipped=0
EARTH_MOON_IOS_MACHINE tpb64l #t runtime-up-ms=150632
IOS_RUN seconds_to_30_frames=223.9
IOS_RUN PASS simulator=CE148143-6605-4730-BD87-7245E99776E6 screenshots=/Users/sto/workspace/datomworld-mobile-hash/build/demo/earth-moon-ios-app
EARTH_MOON_IOS_FRAME frames=60 seconds=75.58719066695052 camera={:yaw 0.0, :pitch 0.0} skipped=0
```

## Desktop regression check

Used the matching Darwin wrapper, BLAKE3 build and original build record from the existing native build. The first attempts lacked the build record and a working mise lookup in the new worktree. Once provisioned, the random fault probe dereferenced a missing var at random_faults.clj:22. It now injects faults at dao.posix.random, where the two native bindings live, while still exercising the yin.vm.linker.random entry. All seven random cases passed. The full macOS rerun used the pinned tools with project config discovery disabled. Linux-only preload cases were outside this run.

```text
MISE_NO_CONFIG=1 bb probe:jolt-crypto
PASS qualify:jolt-libcrypto observes exactly the :qualified entry {:exit 0, :out nil}
PASS random fault injection: freed once, zero before free, no cleanup allocation {:exit 0, :out nil}
SUMMARY ok
```
