#!/bin/sh
# Run at repository root. Keep the baseline on an opt-in test classpath.
set -eu
base=d4efc310
out=target/jolt-admission-r3/reference
mkdir -p "$out/dao/jing" "$out/dao/host"
git cat-file -e "$base^{commit}"
git show "$base:src/cljc/dao/jing/cbor.cljc" |
  sed -e 's/^(ns dao\.jing\.cbor$/(ns dao.jing.cbor-r3-reference/' \
      -e 's/\[dao.host.bytes :as bytes\]/#?(:jolt [dao.host.bytes-r3-reference :as bytes] :default [dao.host.bytes :as bytes])/' \
      -e 's/\[dao.host.text :as text\]/#?(:jolt [dao.host.text-r3-reference :as text] :default [dao.host.text :as text])/' \
  > "$out/dao/jing/cbor_r3_reference.cljc"
for host in bytes text; do
  git show "$base:src/jolt/dao/host/$host.jolt" |
    sed "1s/$host\$/$host-r3-reference/" > "$out/dao/host/${host}_r3_reference.jolt"
done
