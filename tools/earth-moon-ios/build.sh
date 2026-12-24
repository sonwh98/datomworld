#!/usr/bin/env bash
set -euo pipefail
exec bash "$(dirname "$0")/../earth-moon-ios-app/build.sh" "$@"
