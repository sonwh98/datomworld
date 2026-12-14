timeout -k 10s 240s clojure -Sdeps \{:aliases\ \{:local-bench\ \{:extra-paths\ \[\"target/bench/source\"\ \"test\"\]\}\}\} -J-Xms512m -J-Xmx2g -M:local-bench -m yin.vm.bench-candidate register 
