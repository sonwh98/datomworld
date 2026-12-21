(ns debug-cljd
  "Diagnostic cljd compile driver (the :dbg alias): the same path as
  cljd.build/compile-cli, but a failure prints the FULL exception chain
  (class, message, ex-data and stack trace of every cause) instead of
  cljd.build/print-exception, which hides the root message behind the
  blaming titles whenever an emit-stack wrapper is present — the
  message-less 'Faulty form' of the fresh-worktree anomaly.

  Usage: clj -M:clojuredart:dbg [ns ...]  (default: datomworld.demo.main)

  The preflight reports whether the generated ANTLR Dart recognizers
  exist and what the live analyzer answers for them: a fresh worktree
  lacks lib/antlr/python3/*.dart (gitignored /lib/, produced by
  bb gen:antlr), and yin.repl.flutter's require closure needs them."
  (:require [cljd.build :as build]
            [cljd.compiler :as compiler]
            [clojure.java.io :as io]
            [clojure.stacktrace :as st]))

(def generated-dart-files
  ["lib/antlr/python3/Python3Lexer.dart"
   "lib/antlr/python3/Python3LexerBase.dart"
   "lib/antlr/python3/Python3Parser.dart"
   "lib/antlr/python3/Python3ParserBase.dart"])

(def probe-libs
  ["package:datomworld_cljd/antlr/python3/Python3Lexer.dart"
   "package:datomworld_cljd/antlr/python3/Python3Parser.dart"
   "package:antlr4/antlr4.dart"
   "package:flutter/material.dart"])

(defn print-cause-chain [t]
  (println "DEBUG-CLJD: compilation FAILED — full cause chain (outermost first):")
  (loop [e t, i 0]
    (when e
      (println (str "---- cause[" i "] " (.getName (class e)) " ----"))
      (println "message:" (pr-str (ex-message e)))
      (when-let [d (ex-data e)]
        (println "ex-data:" (binding [*print-length* 20
                                      *print-level* 6]
                              (pr-str d))))
      (st/print-stack-trace e 40)
      (recur (ex-cause e) (inc i)))))

(defn -main [& args]
  (binding [build/*ansi* false
            compiler/*lib-path* (str (.getPath (io/file "lib")) "/")]
    (binding [build/*deps* (build/runtime-basis)]
      (let [nses (or (seq (map symbol args))
                     (some-> build/*deps* :cljd/opts :main list))
            user-dir (System/getProperty "user.dir")
            bin (some-> build/*deps* :cljd/opts :kind name)]
        (build/ensure-no-existing!)
        (build/sync-pubspec!)
        (println "DEBUG-CLJD: preflight — generated ANTLR Dart recognizers:")
        (doseq [path generated-dart-files]
          (println (str "  " path " : " (if (.exists (io/file path)) "present" "MISSING"))))
        (when-not (.exists (io/file (first generated-dart-files)))
          (println "  hint: run `bb gen:antlr` first (or use `bb build:demo-cljd`)"))
        (build/exec {:in nil :out nil} bin "pub" "get")
        (let [analyzer-dir (build/ensure-cljd-analyzer!)
              p (build/exec {:async true :in nil :out nil :dir analyzer-dir}
                            bin "pub" "run" "bin/analyzer.dart" user-dir)]
          (try
            (binding [compiler/*hosted* true
                      compiler/*dart-version* nil
                      compiler/analyzer-info nil]
              (set! compiler/analyzer-info (compiler/mk-live-analyzer-info p))
              (println "DEBUG-CLJD: preflight — analyzer lib probes (nil = unresolved):")
              (doseq [lib probe-libs]
                (println (str "  " lib " -> " (pr-str (compiler/analyzer-info lib)))))
              (println "DEBUG-CLJD: compiling" nses)
              (build/compile-core)
              (compiler/recompile nses 1)
              (println "DEBUG-CLJD: compilation succeeded" nses))
            (catch Throwable t
              (print-cause-chain t)
              (System/exit 1))
            (finally
              (.destroy p))))))))
