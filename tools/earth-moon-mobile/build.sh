#!/usr/bin/env bash
# Same portable C source and pin as build:jolt-native. No system OpenSSL on mobile.
set -euo pipefail
cd "$(dirname "$0")/../.."
target=${1:?expected android or ios-sim}
case "$target" in
  android)
    sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}
    ndk=$sdk/ndk/28.2.13676358
    [[ -d $ndk ]] || ndk=$HOME/.local/share/mise/installs/android-sdk/1.0/ndk/28.2.13676358
    ndk=${ANDROID_NDK_HOME:-$ndk}
    cc=("$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android28-clang") ;;
  ios-sim)
    cc=(xcrun --sdk iphonesimulator clang -target arm64-apple-ios15.0-simulator
        -isysroot "$(xcrun --sdk iphonesimulator --show-sdk-path)") ;;
  *) exit 2 ;;
esac
pin=$(bb -e '(let [{:keys [version url sha256 archive-name]}
                   (get-in (clojure.edn/read-string (slurp "jolt-toolchain.edn")) [:native :blake3])]
               (assert (every? string? [version url sha256 archive-name]))
               (println version url sha256 archive-name))')
read -r version url sha256 name <<< "$pin"
archive=build/native/src/$name
out=build/earth-moon-mobile/$target
mkdir -p "$out" build/native/src
if [[ ! -f "$archive" ]]; then
  tmp=$(mktemp "$archive.XXXXXXXX")
  trap 'rm -f "$tmp"' EXIT
  curl -fL "$url" -o "$tmp"
  echo "$sha256  $tmp" | shasum -a 256 -c -
  mv "$tmp" "$archive"
fi
echo "$sha256  $archive" | shasum -a 256 -c -
tar -xzf "$archive" -C "$out" --strip-components 1 "BLAKE3-$version/c"
src=("$out"/c/blake3{,_dispatch,_portable}.c tools/earth-moon-mobile/blake3.c)
if [[ $target == android ]]; then
  # Older W5-E devices can still have the retired direct encoder ABI.
  if [[ -z ${ANDROID_WGPU_LIBRARY:-} ]]; then
    CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="${cc[0]}" cargo build --locked \
      --manifest-path native/jolt-wgpu/Cargo.toml --target-dir native/jolt-wgpu/target \
      --target aarch64-linux-android --release --lib --features test-readback
  fi
  "${cc[@]}" -O2 -DBLAKE3_USE_NEON=0 -I"$out/c" -shared -fPIC "${src[@]}" -o "$out/libearth_moon_hash.so"
else
  objects=()
  for file in "${src[@]}"; do
    obj="$out/${#objects[@]}.o"
    "${cc[@]}" -O2 -DBLAKE3_USE_NEON=0 -I"$out/c" -c "$file" -o "$obj"
    objects+=("$obj")
  done
  xcrun libtool -static -o "$out/libearth_moon_hash.a" "${objects[@]}"
fi
