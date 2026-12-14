timeout -k 10s 180s clojure -Sdeps \{:aliases\ \{:local-bench\ \{:extra-paths\ \[\"target/bench/source\"\ \"test\"\]\}\}\} -M:clojuredart:cljd:local-bench compile --offline yin.vm.bench-candidate 
