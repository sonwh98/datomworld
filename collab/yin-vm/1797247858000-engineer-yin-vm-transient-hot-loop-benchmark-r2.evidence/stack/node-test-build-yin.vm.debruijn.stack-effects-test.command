timeout -k 10s 180s clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge \{:autorun\ false\ :ns-regexp\ \"\^yin\[.\]vm\[.\]debruijn\[.\]stack-effects-test\$\"\} 
