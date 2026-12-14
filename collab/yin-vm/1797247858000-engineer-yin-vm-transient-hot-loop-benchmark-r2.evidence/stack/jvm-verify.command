timeout -k 10s 120s clojure -Sdeps \{:aliases\ \{:local-bench\ \{:extra-paths\ \[\"target/bench/source\"\ \"test\"\]\}\}\} -J-Xms512m -J-Xmx2g -M:local-bench -m yin.vm.bench-candidate stack verify 
