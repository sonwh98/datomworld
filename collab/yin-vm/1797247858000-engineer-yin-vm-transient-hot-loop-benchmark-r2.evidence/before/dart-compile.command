timeout -k 10s 240s clojure -Sdeps \{:aliases\ \{:local-bench\ \{:extra-paths\ \[\"target/bench/source\"\ \"test\"\]\}\}\} -M:clojuredart:cljd:local-bench compile yin.vm.bench-runner 
