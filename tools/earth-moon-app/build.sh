#!/usr/bin/env bash
set -euo pipefail
exec bash "$(dirname "$0")/../earth-moon-launcher-app/build.sh" "$@"
