# dao.star.driver Dart compile failure

Base: origin/master a514da7f. The direct compile reproduced the nightly failure.

## Cause and fix

The namespace `dao.star.signals`, required by `dao.star.driver`, guarded its JVM JSON require with `#?(:clj ...)` alone. ClojureDart also includes the `:clj` reader feature; it selected this clause and remapped `clojure.data.json` to `cljd.data.json`, which is absent. The outer cljd error printer hid the nested cause. This is a reader conditional portability error, not evidence of a compiler recursion or stack overflow. The fix explicitly selects an empty splicing branch for `:cljd` before the JVM branch, leaving Dart's `dart:convert` path and the JVM parser unchanged. The original nightly's order sensitivity is not established by this reproduction.

The diagnostic requires the test path: `clojure -M:clojuredart:cljd:dbg dao.star.driver-peer-test`. The first attempt without `:cljd` exited 1 because it could not locate the test namespace; it did not diagnose the failure. All generated ANTLR files and analyzer probes were present on the corrected run. The diagnostic prints up to 40 stack frames per cause; its captured output ended after the innermost ex-data because its `System/exit` did not flush the remaining stack trace. The entire captured exception output follows.

## Captured exception

```text
DEBUG-CLJD: compilation FAILED — full cause chain (outermost first):
---- cause[0] clojure.lang.ExceptionInfo ----
message: "compiling namespace dao.star.driver-peer-test"
ex-data: {}
clojure.lang.ExceptionInfo: compiling namespace dao.star.driver-peer-test
{}
 at cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5020)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$recompile$fn__8502.invoke (compiler.cljc:5125)
    cljd.compiler$recompile.invokeStatic (compiler.cljc:5117)
    cljd.compiler$recompile.invoke (compiler.cljc:5105)
    debug_cljd$_main.invokeStatic (debug_cljd.clj:74)
    debug_cljd$_main.doInvoke (debug_cljd.clj:45)
    clojure.lang.RestFn.applyTo (RestFn.java:140)
    clojure.lang.Var.applyTo (Var.java:707)
    clojure.core$apply.invokeStatic (core.clj:667)
    clojure.main$main_opt.invokeStatic (main.clj:515)
    clojure.main$main_opt.invoke (main.clj:511)
    clojure.main$main.invokeStatic (main.clj:665)
    clojure.main$main.doInvoke (main.clj:617)
    clojure.lang.RestFn.applyTo (RestFn.java:140)
    clojure.lang.Var.applyTo (Var.java:707)
    clojure.main.main (main.java:40)
---- cause[1] clojure.lang.ExceptionInfo ----
message: "Error while host-compiling dao/star/driver_peer_test.cljc (ns dao.star.driver-peer-test (:require [clojure.test :refer [deftest is]] [clojure.string :as str] [dao.await :as await] [dao.lease :as dl] [dao.star.driver :as driver] [dao.star.facts :as facts] [dao.star.lease :as lease] [dao.star.ui :as ui] [dao.stream :as stream] [dao.stream.memory-log :as log] [dao.stream.ringbuffer :as ring] [yang.gui :as gui] [yang.html :as html] [yang.postgraphics.wgpu :as wgpu] [yang.postgraphics.wgpu.draw2d :as draw2d] [yang.postgraphics.wgpu.text :as text]))"
ex-data: #:cljd.compiler{:emit-stack [(ns dao.star.driver-peer-test (:require [clojure.test :refer [deftest is]] [clojure.string :as str] [dao.await :as await] [dao.lease :as dl] [dao.star.driver :as driver] [dao.star.facts :as facts] [dao.star.lease :as lease] [dao.star.ui :as ui] [dao.stream :as stream] [dao.stream.memory-log :as log] [dao.stream.ringbuffer :as ring] [yang.gui :as gui] [yang.html :as html] [yang.postgraphics.wgpu :as wgpu] [yang.postgraphics.wgpu.draw2d :as draw2d] [yang.postgraphics.wgpu.text :as text]))]}
clojure.lang.ExceptionInfo: Error while host-compiling dao/star/driver_peer_test.cljc (ns dao.star.driver-peer-test (:require [clojure.test :refer [deftest is]] [clojure.string :as str] [dao.await :as await] [dao.lease :as dl] [dao.star.driver :as driver] [dao.star.facts :as facts] [dao.star.lease :as lease] [dao.star.ui :as ui] [dao.stream :as stream] [dao.stream.memory-log :as log] [dao.stream.ringbuffer :as ring] [yang.gui :as gui] [yang.html :as html] [yang.postgraphics.wgpu :as wgpu] [yang.postgraphics.wgpu.draw2d :as draw2d] [yang.postgraphics.wgpu.text :as text]))
#:cljd.compiler{:emit-stack [(ns dao.star.driver-peer-test (:require [clojure.test :refer [deftest is]] [clojure.string :as str] [dao.await :as await] [dao.lease :as dl] [dao.star.driver :as driver] [dao.star.facts :as facts] [dao.star.lease :as lease] [dao.star.ui :as ui] [dao.stream :as stream] [dao.stream.memory-log :as log] [dao.stream.ringbuffer :as ring] [yang.gui :as gui] [yang.html :as html] [yang.postgraphics.wgpu :as wgpu] [yang.postgraphics.wgpu.draw2d :as draw2d] [yang.postgraphics.wgpu.text :as text]))]}
 at cljd.compiler$host_eval.invokeStatic (compiler.cljc:3891)
    cljd.compiler$host_eval.invoke (compiler.cljc:3838)
    cljd.compiler$host_load_input$fn__8348.invoke (compiler.cljc:4957)
    cljd.compiler$host_load_input.invokeStatic (compiler.cljc:4957)
    cljd.compiler$host_load_input.invoke (compiler.cljc:4948)
    cljd.compiler$compile_url$fn__8377.invoke (compiler.cljc:5009)
    cljd.compiler$compile_url.invokeStatic (compiler.cljc:5008)
    cljd.compiler$compile_url.invoke (compiler.cljc:5001)
    cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5026)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$recompile$fn__8502.invoke (compiler.cljc:5125)
    cljd.compiler$recompile.invokeStatic (compiler.cljc:5117)
    cljd.compiler$recompile.invoke (compiler.cljc:5105)
    debug_cljd$_main.invokeStatic (debug_cljd.clj:74)
    debug_cljd$_main.doInvoke (debug_cljd.clj:45)
    clojure.lang.RestFn.applyTo (RestFn.java:140)
    clojure.lang.Var.applyTo (Var.java:707)
    clojure.core$apply.invokeStatic (core.clj:667)
    clojure.main$main_opt.invokeStatic (main.clj:515)
    clojure.main$main_opt.invoke (main.clj:511)
    clojure.main$main.invokeStatic (main.clj:665)
    clojure.main$main.doInvoke (main.clj:617)
    clojure.lang.RestFn.applyTo (RestFn.java:140)
    clojure.lang.Var.applyTo (Var.java:707)
    clojure.main.main (main.java:40)
---- cause[2] clojure.lang.ExceptionInfo ----
message: "compiling namespace dao.star.driver"
ex-data: {}
clojure.lang.ExceptionInfo: compiling namespace dao.star.driver
{}
 at cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5020)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$emit_ns$iter__7363__7367$fn__7368.invoke (compiler.cljc:3591)
    clojure.lang.LazySeq.force (LazySeq.java:50)
    clojure.lang.LazySeq.realize (LazySeq.java:87)
    clojure.lang.LazySeq.seq (LazySeq.java:104)
    clojure.lang.Cons.next (Cons.java:41)
    clojure.lang.RT.next (RT.java:733)
    clojure.core$next__5472.invokeStatic (core.clj:64)
    clojure.core.protocols$naive_seq_reduce.invokeStatic (protocols.clj:62)
    clojure.core.protocols$interface_or_naive_reduce.invokeStatic (protocols.clj:71)
    clojure.core.protocols$fn__8274.invokeStatic (protocols.clj:136)
    clojure.core.protocols/fn (protocols.clj:123)
    clojure.core.protocols$fn__8233$G__8228__8242.invoke (protocols.clj:19)
    clojure.core.protocols$seq_reduce.invokeStatic (protocols.clj:31)
    clojure.core.protocols$fn__8266.invokeStatic (protocols.clj:74)
    clojure.core.protocols/fn (protocols.clj:74)
    clojure.core.protocols$fn__8207$G__8202__8220.invoke (protocols.clj:13)
    clojure.core$reduce.invokeStatic (core.clj:6965)
    clojure.core$reduce.invoke (core.clj:6947)
    cljd.compiler$emit_ns.invokeStatic (compiler.cljc:3578)
    cljd.compiler$emit_ns.invoke (compiler.cljc:3545)
    cljd.compiler$host_eval.invokeStatic (compiler.cljc:3845)
    cljd.compiler$host_eval.invoke (compiler.cljc:3838)
    cljd.compiler$host_load_input$fn__8348.invoke (compiler.cljc:4957)
    cljd.compiler$host_load_input.invokeStatic (compiler.cljc:4957)
    cljd.compiler$host_load_input.invoke (compiler.cljc:4948)
    cljd.compiler$compile_url$fn__8377.invoke (compiler.cljc:5009)
    cljd.compiler$compile_url.invokeStatic (compiler.cljc:5008)
    cljd.compiler$compile_url.invoke (compiler.cljc:5001)
    cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5026)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$recompile$fn__8502.invoke (compiler.cljc:5125)
    cljd.compiler$recompile.invokeStatic (compiler.cljc:5117)
    cljd.compiler$recompile.invoke (compiler.cljc:5105)
    debug_cljd$_main.invokeStatic (debug_cljd.clj:74)
    debug_cljd$_main.doInvoke (debug_cljd.clj:45)
    clojure.lang.RestFn.applyTo (RestFn.java:140)
    clojure.lang.Var.applyTo (Var.java:707)
    clojure.core$apply.invokeStatic (core.clj:667)
---- cause[3] clojure.lang.ExceptionInfo ----
message: "Error while host-compiling dao/star/driver.cljc (ns dao.star.driver \"The dao.star Mode 1 driver (docs/design/dao.star.md, Flow and Liveness).\\n\\n   Per session the driver parks a real `yin.vm` continuation through\\n   `dao.await`: one VM per session, whose program is pure sequential logic\\n   reading its input medium (`in`) and emitting model values on its view medium\\n   (`out`).  The driver does all the I/O.  It reads the session's routed\\n   inputs with its own cursor, steps the parked continuation, drains the view\\n   medium for the new model, mints the successor occurrence, appends the\\n   consumption fact, and only after that append answers `ok` projects the\\n   model to the configured peers.  The program never appends an effect.\\n\\n   Peers lower a shared dao.star.ui snapshot. Legacy HTTP compositions\\n   supply `(project-fn occurrence-id model)` and `(begin-fn lineage)`.\\n   Subscribe and stale requests re-project the stored latest\\n   `{:occurrence O :model m}` without resuming the VM.\\n\\n   The driver observes its grants before it consumes or projects, renews the\\n   lineage lease on each consumed input and on its tick while a subscription is\\n   open, stops at its bound (an input arriving then is handled as begin), and\\n   releases on halt.\" (:require [dao.await :as await] [dao.lease :as dl] [dao.star.facts :as facts] [dao.star.lease :as lease] [dao.star.signals :as signals] [dao.star.ui :as ui] [dao.stream :as stream] [dao.stream.ringbuffer :as ring] [yin.vm.ucf.holder.kernel :as holder-kernel]))"
ex-data: #:cljd.compiler{:emit-stack [(ns dao.star.driver "The dao.star Mode 1 driver (docs/design/dao.star.md, Flow and Liveness).\n\n   Per session the driver parks a real `yin.vm` continuation through\n   `dao.await`: one VM per session, whose program is pure sequential logic\n   reading its input medium (`in`) and emitting model values on its view medium\n   (`out`).  The driver does all the I/O.  It reads the session's routed\n   inputs with its own cursor, steps the parked continuation, drains the view\n   medium for the new model, mints the successor occurrence, appends the\n   consumption fact, and only after that append answers `ok` projects the\n   model to the configured peers.  The program never appends an effect.\n\n   Peers lower a shared dao.star.ui snapshot. Legacy HTTP compositions\n   supply `(project-fn occurrence-id model)` and `(begin-fn lineage)`.\n   Subscribe and stale requests re-project the stored latest\n   `{:occurrence O :model m}` without resuming the VM.\n\n   The driver observes its grants before it consumes or projects, renews the\n   lineage lease on each consumed input and on its tick while a subscription is\n   open, stops at its bound (an input arriving then is handled as begin), and\n   releases on halt." (:require [dao.await :as await] [dao.lease :as dl] [dao.star.facts :as facts] [dao.star.lease :as lease] [dao.star.signals :as signals] [dao.star.ui :as ui] [dao.stream :as stream] [dao.stream.ringbuffer :as ring] [yin.vm.ucf.holder.kernel :as holder-kernel]))]}
clojure.lang.ExceptionInfo: Error while host-compiling dao/star/driver.cljc (ns dao.star.driver "The dao.star Mode 1 driver (docs/design/dao.star.md, Flow and Liveness).\n\n   Per session the driver parks a real `yin.vm` continuation through\n   `dao.await`: one VM per session, whose program is pure sequential logic\n   reading its input medium (`in`) and emitting model values on its view medium\n   (`out`).  The driver does all the I/O.  It reads the session's routed\n   inputs with its own cursor, steps the parked continuation, drains the view\n   medium for the new model, mints the successor occurrence, appends the\n   consumption fact, and only after that append answers `ok` projects the\n   model to the configured peers.  The program never appends an effect.\n\n   Peers lower a shared dao.star.ui snapshot. Legacy HTTP compositions\n   supply `(project-fn occurrence-id model)` and `(begin-fn lineage)`.\n   Subscribe and stale requests re-project the stored latest\n   `{:occurrence O :model m}` without resuming the VM.\n\n   The driver observes its grants before it consumes or projects, renews the\n   lineage lease on each consumed input and on its tick while a subscription is\n   open, stops at its bound (an input arriving then is handled as begin), and\n   releases on halt." (:require [dao.await :as await] [dao.lease :as dl] [dao.star.facts :as facts] [dao.star.lease :as lease] [dao.star.signals :as signals] [dao.star.ui :as ui] [dao.stream :as stream] [dao.stream.ringbuffer :as ring] [yin.vm.ucf.holder.kernel :as holder-kernel]))
#:cljd.compiler{:emit-stack [(ns dao.star.driver "The dao.star Mode 1 driver (docs/design/dao.star.md, Flow and Liveness).\n\n   Per session the driver parks a real `yin.vm` continuation through\n   `dao.await`: one VM per session, whose program is pure sequential logic\n   reading its input medium (`in`) and emitting model values on its view medium\n   (`out`).  The driver does all the I/O.  It reads the session's routed\n   inputs with its own cursor, steps the parked continuation, drains the view\n   medium for the new model, mints the successor occurrence, appends the\n   consumption fact, and only after that append answers `ok` projects the\n   model to the configured peers.  The program never appends an effect.\n\n   Peers lower a shared dao.star.ui snapshot. Legacy HTTP compositions\n   supply `(project-fn occurrence-id model)` and `(begin-fn lineage)`.\n   Subscribe and stale requests re-project the stored latest\n   `{:occurrence O :model m}` without resuming the VM.\n\n   The driver observes its grants before it consumes or projects, renews the\n   lineage lease on each consumed input and on its tick while a subscription is\n   open, stops at its bound (an input arriving then is handled as begin), and\n   releases on halt." (:require [dao.await :as await] [dao.lease :as dl] [dao.star.facts :as facts] [dao.star.lease :as lease] [dao.star.signals :as signals] [dao.star.ui :as ui] [dao.stream :as stream] [dao.stream.ringbuffer :as ring] [yin.vm.ucf.holder.kernel :as holder-kernel]))]}
 at cljd.compiler$host_eval.invokeStatic (compiler.cljc:3891)
    cljd.compiler$host_eval.invoke (compiler.cljc:3838)
    cljd.compiler$host_load_input$fn__8348.invoke (compiler.cljc:4957)
    cljd.compiler$host_load_input.invokeStatic (compiler.cljc:4957)
    cljd.compiler$host_load_input.invoke (compiler.cljc:4948)
    cljd.compiler$compile_url$fn__8377.invoke (compiler.cljc:5009)
    cljd.compiler$compile_url.invokeStatic (compiler.cljc:5008)
    cljd.compiler$compile_url.invoke (compiler.cljc:5001)
    cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5026)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$emit_ns$iter__7363__7367$fn__7368.invoke (compiler.cljc:3591)
    clojure.lang.LazySeq.force (LazySeq.java:50)
    clojure.lang.LazySeq.realize (LazySeq.java:87)
    clojure.lang.LazySeq.seq (LazySeq.java:104)
    clojure.lang.Cons.next (Cons.java:41)
    clojure.lang.RT.next (RT.java:733)
    clojure.core$next__5472.invokeStatic (core.clj:64)
    clojure.core.protocols$naive_seq_reduce.invokeStatic (protocols.clj:62)
    clojure.core.protocols$interface_or_naive_reduce.invokeStatic (protocols.clj:71)
    clojure.core.protocols$fn__8274.invokeStatic (protocols.clj:136)
    clojure.core.protocols/fn (protocols.clj:123)
    clojure.core.protocols$fn__8233$G__8228__8242.invoke (protocols.clj:19)
    clojure.core.protocols$seq_reduce.invokeStatic (protocols.clj:31)
    clojure.core.protocols$fn__8266.invokeStatic (protocols.clj:74)
    clojure.core.protocols/fn (protocols.clj:74)
    clojure.core.protocols$fn__8207$G__8202__8220.invoke (protocols.clj:13)
    clojure.core$reduce.invokeStatic (core.clj:6965)
    clojure.core$reduce.invoke (core.clj:6947)
    cljd.compiler$emit_ns.invokeStatic (compiler.cljc:3578)
    cljd.compiler$emit_ns.invoke (compiler.cljc:3545)
    cljd.compiler$host_eval.invokeStatic (compiler.cljc:3845)
    cljd.compiler$host_eval.invoke (compiler.cljc:3838)
    cljd.compiler$host_load_input$fn__8348.invoke (compiler.cljc:4957)
    cljd.compiler$host_load_input.invokeStatic (compiler.cljc:4957)
    cljd.compiler$host_load_input.invoke (compiler.cljc:4948)
    cljd.compiler$compile_url$fn__8377.invoke (compiler.cljc:5009)
    cljd.compiler$compile_url.invokeStatic (compiler.cljc:5008)
    cljd.compiler$compile_url.invoke (compiler.cljc:5001)
    cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5026)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
---- cause[4] clojure.lang.ExceptionInfo ----
message: "compiling namespace dao.star.signals"
ex-data: {}
clojure.lang.ExceptionInfo: compiling namespace dao.star.signals
{}
 at cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5020)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$emit_ns$iter__7363__7367$fn__7368.invoke (compiler.cljc:3591)
    clojure.lang.LazySeq.force (LazySeq.java:50)
    clojure.lang.LazySeq.realize (LazySeq.java:87)
    clojure.lang.LazySeq.seq (LazySeq.java:104)
    clojure.lang.Cons.next (Cons.java:41)
    clojure.lang.RT.next (RT.java:733)
    clojure.core$next__5472.invokeStatic (core.clj:64)
    clojure.core.protocols$naive_seq_reduce.invokeStatic (protocols.clj:62)
    clojure.core.protocols$interface_or_naive_reduce.invokeStatic (protocols.clj:71)
    clojure.core.protocols$fn__8274.invokeStatic (protocols.clj:136)
    clojure.core.protocols/fn (protocols.clj:123)
    clojure.core.protocols$fn__8233$G__8228__8242.invoke (protocols.clj:19)
    clojure.core.protocols$seq_reduce.invokeStatic (protocols.clj:31)
    clojure.core.protocols$fn__8266.invokeStatic (protocols.clj:74)
    clojure.core.protocols/fn (protocols.clj:74)
    clojure.core.protocols$fn__8207$G__8202__8220.invoke (protocols.clj:13)
    clojure.core$reduce.invokeStatic (core.clj:6965)
    clojure.core$reduce.invoke (core.clj:6947)
    cljd.compiler$emit_ns.invokeStatic (compiler.cljc:3578)
    cljd.compiler$emit_ns.invoke (compiler.cljc:3545)
    cljd.compiler$host_eval.invokeStatic (compiler.cljc:3845)
    cljd.compiler$host_eval.invoke (compiler.cljc:3838)
    cljd.compiler$host_load_input$fn__8348.invoke (compiler.cljc:4957)
    cljd.compiler$host_load_input.invokeStatic (compiler.cljc:4957)
    cljd.compiler$host_load_input.invoke (compiler.cljc:4948)
    cljd.compiler$compile_url$fn__8377.invoke (compiler.cljc:5009)
    cljd.compiler$compile_url.invokeStatic (compiler.cljc:5008)
    cljd.compiler$compile_url.invoke (compiler.cljc:5001)
    cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5026)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$emit_ns$iter__7363__7367$fn__7368.invoke (compiler.cljc:3591)
    clojure.lang.LazySeq.force (LazySeq.java:50)
    clojure.lang.LazySeq.realize (LazySeq.java:87)
    clojure.lang.LazySeq.seq (LazySeq.java:104)
    clojure.lang.Cons.next (Cons.java:41)
    clojure.lang.RT.next (RT.java:733)
    clojure.core$next__5472.invokeStatic (core.clj:64)
    clojure.core.protocols$naive_seq_reduce.invokeStatic (protocols.clj:62)
---- cause[5] clojure.lang.ExceptionInfo ----
message: "Error while host-compiling dao/star/signals.cljc (ns dao.star.signals \"Decode a request's client signals from an `:http/request` event\\n   (docs/design/dao.star.md, Signals).\\n\\n   Missing, malformed and non-map inputs answer `{}`. GET and DELETE\\n   carry signals in the query parameter, other methods in the JSON body.\" (:require [clojure.string :as str] [dao.host.bytes :as bytes] [dao.host.text :as text] [\"dart:convert\" :as convert] [\"dart:core\" :as dart] [clojure.data.json :as json]))"
ex-data: #:cljd.compiler{:emit-stack [(ns dao.star.signals "Decode a request's client signals from an `:http/request` event\n   (docs/design/dao.star.md, Signals).\n\n   Missing, malformed and non-map inputs answer `{}`. GET and DELETE\n   carry signals in the query parameter, other methods in the JSON body." (:require [clojure.string :as str] [dao.host.bytes :as bytes] [dao.host.text :as text] ["dart:convert" :as convert] ["dart:core" :as dart] [clojure.data.json :as json]))]}
clojure.lang.ExceptionInfo: Error while host-compiling dao/star/signals.cljc (ns dao.star.signals "Decode a request's client signals from an `:http/request` event\n   (docs/design/dao.star.md, Signals).\n\n   Missing, malformed and non-map inputs answer `{}`. GET and DELETE\n   carry signals in the query parameter, other methods in the JSON body." (:require [clojure.string :as str] [dao.host.bytes :as bytes] [dao.host.text :as text] ["dart:convert" :as convert] ["dart:core" :as dart] [clojure.data.json :as json]))
#:cljd.compiler{:emit-stack [(ns dao.star.signals "Decode a request's client signals from an `:http/request` event\n   (docs/design/dao.star.md, Signals).\n\n   Missing, malformed and non-map inputs answer `{}`. GET and DELETE\n   carry signals in the query parameter, other methods in the JSON body." (:require [clojure.string :as str] [dao.host.bytes :as bytes] [dao.host.text :as text] ["dart:convert" :as convert] ["dart:core" :as dart] [clojure.data.json :as json]))]}
 at cljd.compiler$host_eval.invokeStatic (compiler.cljc:3891)
    cljd.compiler$host_eval.invoke (compiler.cljc:3838)
    cljd.compiler$host_load_input$fn__8348.invoke (compiler.cljc:4957)
    cljd.compiler$host_load_input.invokeStatic (compiler.cljc:4957)
    cljd.compiler$host_load_input.invoke (compiler.cljc:4948)
    cljd.compiler$compile_url$fn__8377.invoke (compiler.cljc:5009)
    cljd.compiler$compile_url.invokeStatic (compiler.cljc:5008)
    cljd.compiler$compile_url.invoke (compiler.cljc:5001)
    cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5026)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$emit_ns$iter__7363__7367$fn__7368.invoke (compiler.cljc:3591)
    clojure.lang.LazySeq.force (LazySeq.java:50)
    clojure.lang.LazySeq.realize (LazySeq.java:87)
    clojure.lang.LazySeq.seq (LazySeq.java:104)
    clojure.lang.Cons.next (Cons.java:41)
    clojure.lang.RT.next (RT.java:733)
    clojure.core$next__5472.invokeStatic (core.clj:64)
    clojure.core.protocols$naive_seq_reduce.invokeStatic (protocols.clj:62)
    clojure.core.protocols$interface_or_naive_reduce.invokeStatic (protocols.clj:71)
    clojure.core.protocols$fn__8274.invokeStatic (protocols.clj:136)
    clojure.core.protocols/fn (protocols.clj:123)
    clojure.core.protocols$fn__8233$G__8228__8242.invoke (protocols.clj:19)
    clojure.core.protocols$seq_reduce.invokeStatic (protocols.clj:31)
    clojure.core.protocols$fn__8266.invokeStatic (protocols.clj:74)
    clojure.core.protocols/fn (protocols.clj:74)
    clojure.core.protocols$fn__8207$G__8202__8220.invoke (protocols.clj:13)
    clojure.core$reduce.invokeStatic (core.clj:6965)
    clojure.core$reduce.invoke (core.clj:6947)
    cljd.compiler$emit_ns.invokeStatic (compiler.cljc:3578)
    cljd.compiler$emit_ns.invoke (compiler.cljc:3545)
    cljd.compiler$host_eval.invokeStatic (compiler.cljc:3845)
    cljd.compiler$host_eval.invoke (compiler.cljc:3838)
    cljd.compiler$host_load_input$fn__8348.invoke (compiler.cljc:4957)
    cljd.compiler$host_load_input.invokeStatic (compiler.cljc:4957)
    cljd.compiler$host_load_input.invoke (compiler.cljc:4948)
    cljd.compiler$compile_url$fn__8377.invoke (compiler.cljc:5009)
    cljd.compiler$compile_url.invokeStatic (compiler.cljc:5008)
    cljd.compiler$compile_url.invoke (compiler.cljc:5001)
    cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5026)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
---- cause[6] clojure.lang.ExceptionInfo ----
message: "compiling namespace cljd.data.json"
ex-data: {}
clojure.lang.ExceptionInfo: compiling namespace cljd.data.json
{}
 at cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5020)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$emit_ns$iter__7363__7367$fn__7368.invoke (compiler.cljc:3591)
    clojure.lang.LazySeq.force (LazySeq.java:50)
    clojure.lang.LazySeq.realize (LazySeq.java:87)
    clojure.lang.LazySeq.seq (LazySeq.java:104)
    clojure.lang.Cons.next (Cons.java:41)
    clojure.lang.RT.next (RT.java:733)
    clojure.core$next__5472.invokeStatic (core.clj:64)
    clojure.core.protocols$naive_seq_reduce.invokeStatic (protocols.clj:62)
    clojure.core.protocols$interface_or_naive_reduce.invokeStatic (protocols.clj:71)
    clojure.core.protocols$fn__8274.invokeStatic (protocols.clj:136)
    clojure.core.protocols/fn (protocols.clj:123)
    clojure.core.protocols$fn__8233$G__8228__8242.invoke (protocols.clj:19)
    clojure.core.protocols$seq_reduce.invokeStatic (protocols.clj:31)
    clojure.core.protocols$fn__8266.invokeStatic (protocols.clj:74)
    clojure.core.protocols/fn (protocols.clj:74)
    clojure.core.protocols$fn__8207$G__8202__8220.invoke (protocols.clj:13)
    clojure.core$reduce.invokeStatic (core.clj:6965)
    clojure.core$reduce.invoke (core.clj:6947)
    cljd.compiler$emit_ns.invokeStatic (compiler.cljc:3578)
    cljd.compiler$emit_ns.invoke (compiler.cljc:3545)
    cljd.compiler$host_eval.invokeStatic (compiler.cljc:3845)
    cljd.compiler$host_eval.invoke (compiler.cljc:3838)
    cljd.compiler$host_load_input$fn__8348.invoke (compiler.cljc:4957)
    cljd.compiler$host_load_input.invokeStatic (compiler.cljc:4957)
    cljd.compiler$host_load_input.invoke (compiler.cljc:4948)
    cljd.compiler$compile_url$fn__8377.invoke (compiler.cljc:5009)
    cljd.compiler$compile_url.invokeStatic (compiler.cljc:5008)
    cljd.compiler$compile_url.invoke (compiler.cljc:5001)
    cljd.compiler$compile_namespace.invokeStatic (compiler.cljc:5026)
    cljd.compiler$compile_namespace.invoke (compiler.cljc:5016)
    cljd.compiler$emit_ns$iter__7363__7367$fn__7368.invoke (compiler.cljc:3591)
    clojure.lang.LazySeq.force (LazySeq.java:50)
    clojure.lang.LazySeq.realize (LazySeq.java:87)
    clojure.lang.LazySeq.seq (LazySeq.java:104)
    clojure.lang.Cons.next (Cons.java:41)
    clojure.lang.RT.next (RT.java:733)
    clojure.core$next__5472.invokeStatic (core.clj:64)
    clojure.core.protocols$naive_seq_reduce.invokeStatic (protocols.clj:62)
---- cause[7] clojure.lang.ExceptionInfo ----
message: "Could not locate cljd/data/json.cljd or cljd/data/json.cljc"
ex-data: {:ns cljd.data.json}

```

## Verification

- `mise trust`: rc 0; `npm ci --silent`: rc 0; `bb build:yin-repl-peer`: rc 0 (includes `gen:antlr`, cache hit).
- Before fix: direct `clojure -M:clojuredart:cljd compile dao.star.driver-peer-test`: rc 1; diagnostic with `:cljd:dbg`: rc 1.
- After fix: direct compile: rc 0.
- `bb src/dev/cljd_agg.clj --only dao.star.driver-peer-test`: rc 0 twice, each fresh compile and 5 tests passed.
- `clojure -M:test -n dao.star.driver-peer-test`: rc 0, 5 tests, 49 assertions, 0 failures/errors (before and after fix).
- `clojure -M:kondo --lint src/cljc/dao/star/signals.cljc`: rc 0, 0 errors/warnings.
- Full nightly bundle compile: rc 0, using all 374 namespaces and their original ordering extracted from the 20261230-0539 compile log; this is a compile check, not a full Flutter test run.
