#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
args=(--keep-running)
action=build
while (($#)); do
  case "$1" in
    --auto-close) args=() ;;
    --gate) action=test ;;
    --help) echo 'Usage: bb demo:earth-moon-ios [--auto-close] [--gate]'; exit 0 ;;
    *) echo "Unsupported launcher option: $1" >&2; exit 2 ;;
  esac
  shift
done
bash tools/earth-moon-ios-app/build.sh "$action"
exec bash tools/earth-moon-ios-app/run.sh ${args[@]+"${args[@]}"}
