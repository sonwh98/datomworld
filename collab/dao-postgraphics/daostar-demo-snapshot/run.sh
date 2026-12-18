#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
exec clojure -Sdeps '{:aliases {:daostar-demo {:extra-paths ["tools/daostar-demo/src" "demo/daostar-cart/resources"]}}}' -M:daostar-demo -m daostar-demo.main "$@"
