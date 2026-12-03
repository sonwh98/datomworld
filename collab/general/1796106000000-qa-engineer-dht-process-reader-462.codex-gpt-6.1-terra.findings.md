# DHT process reader 462: findings

Classification: (a), stale golden. Branch `fix/dhtproc-462` starts at
`origin/master` 7734fcc7. The test launches `clojure.main -m yin.shell.main`
directly (`test/yin/repl/dht_process_test.clj`, `jvm-command`), not the
`bb yin-repl` launcher. Merge 20dbfe76 changes launcher/bootstrap files, not
that command. Its first parent is bc9f459d, the actual pre-Guile-launcher
head. The focused test reproduced the same red there (rc 1, 1 test, 34
assertions, 1 failure, 0 errors) on the reported d3fb4565, and on 7734fcc7 (same counts and rc).

The reader hydrates the index, answers `:loaded`, and returns both rows. The
old assertion compares `(pr-str expected)` literally against the shell text:
`#{[answer] [4242]}` versus `#{[4242] ['answer]}`. The shell formats values
through `src/cljc/yin/repl/driver.cljc` `format-value`; `src/cljc/yin/repl.cljc`
`quote-symbols` (lines 618–651) traverses sets and quotes symbols, and set
iteration order is not a contract. The set traversal was restored into the
integration tree at a0329ed9, before the Guile merge. This is a rendering
golden drift, not a missing index, rejected child identity, or stalled fetch.

The test-only fix reads the matching result with `*read-eval*` disabled,
normalizes the shell's quoted-symbol rendering and compares the complete set
of rows with the host query result. On 7734fcc7 with the fix, the same focused
test returned rc 0, 1 test, 34 assertions, 0 failures, 0 errors. Both
worktrees generated ANTLR and built the required Node peer; tests were run
serially on jupiter. `clojure -M:kondo --lint test/yin/repl/dht_process_test.clj` returned rc 0 (0 errors, 0 warnings). The complete reader-d merged stdout/stderr captured at
the failing assertion on 7734fcc7 follows (through the assertion deadline):

```text
Loading initial Timbre config from: :default
WARNING: load already refers to: #'clojure.core/load in namespace: yin.vm.encoder, being replaced by: #'yin.vm.encoder/load
dht: binding 127.0.0.1:0 (ephemeral); peers 127.0.0.1:57922
dht: fetch-only, nothing this node holds is shared (--dht-publish shares it)
dht: a (require ...) of a module this node does not hold may fetch its code from peers; it stays pending until the load ends, and (abandon) gives it up
dht: no --dht-key: (yin.link/publish ...) is refused; names are still read, resolved, loaded and linked
yin> dht: node b3698c7213c6f629 listening on 127.0.0.1:43409; peers: 127.0.0.1:57922; fetch-only
yin> dht: hydrated :segment/blake3-7d9fd1d3ed043c1bc69a9861ad15e9ca689945844d1fedc5a2faeae3a0966713, 19 datoms, 5 blobs fetched; evaluation admitted
'dao.space.query
#{["a34a0b47-6b5b-4825-b877-a7945092cbda"]}
yin> dht: published :segment/blake3-264ed6a85898a7cbab3d83d6b159530b3e2bbfd4bb9274b74640dbfb23bdfc39 (8 blobs), NOT acknowledged: publication is off: this node fetches only; start with --dht-publish to share; 8 of 8 blobs not sent; not retrying (every remaining failure is final); the local copy is durable
dht: published :segment/blake3-8a75c720ae1c59fff9f5432c84c293b0d22a48737021269fd9b113419601d6bd (11 blobs), NOT acknowledged: publication is off: this node fetches only; start with --dht-publish to share; 11 of 11 blobs not sent; not retrying (every remaining failure is final); the local copy is durable
yin> 'dao.space.dht
;; require still pending; lines typed meanwhile run when it completes, (abandon) gives up

:loaded
yin> dht: published :segment/blake3-9154406487f82e16334637fd9e218f9172d13148ee5998a67ffdd078807d96e9 (10 blobs), NOT acknowledged: publication is off: this node fetches only; start with --dht-publish to share; 10 of 10 blobs not sent; not retrying (every remaining failure is final); the local copy is durable
dht: published :segment/blake3-b1a1476f1d5609d2552b6a2e63f6bbefc7902c12a4174dabbf7ef1379882457d (10 blobs), NOT acknowledged: publication is off: this node fetches only; start with --dht-publish to share; 10 of 10 blobs not sent; not retrying (every remaining failure is final); the local copy is durable
;; require still pending; lines typed meanwhile run when it completes, (abandon) gives up

#{[4242] ['answer]}
yin> dht: published :segment/blake3-d6d29a2c245ad00eb94274331d58cca0d39ecdadf31a999782489a049fd9b67a (11 blobs), NOT acknowledged: publication is off: this node fetches only; start with --dht-publish to share; 11 of 11 blobs not sent; not retrying (every remaining failure is final); the local copy is durable
```
