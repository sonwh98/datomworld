#!/bin/sh
set -eu

if [ "$#" -ne 1 ]; then
  echo "Usage: $0 OUTPUT" >&2
  exit 2
fi

case "$1" in
  /*) output=$1 ;;
  *) output=$PWD/$1 ;;
esac

repo=$(CDPATH='' cd -- "$(dirname -- "$0")/../.." && pwd)
jolt=${JOLT_EXE:-$HOME/workspace/jolt/bin/jolt}
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir "$stage/resources"
ln -s "$repo/src/jolt" "$stage/jolt-src"
ln -s "$repo/src/cljc" "$stage/cljc-src"
ln -s "$repo/src/clj" "$stage/clj-src"
ln -s "$repo/jolt-toolchain.edn" "$stage/jolt-toolchain.edn"
mkdir "$stage/build"
ln -s "$repo/build/native" "$stage/build/native"
cp "$repo/demo/daostar-cart/resources/public/js/datastar.js" "$stage/resources/"
cat > "$stage/deps.edn" <<'EDN'
{:paths ["jolt-src" "cljc-src" "clj-src" "resources"]
 :jolt/build {:embed ["resources"]}}
EDN

cd "$stage"
export JOLT_PWD="$stage"
"$jolt" -M -e "(require 'dao.star.standalone-main) (println (dao.star.standalone-main/embed-ast! (str (System/getProperty \"user.dir\") \"/resources\")))"
"$jolt" build -m dao.star.standalone-main -o "$output"
