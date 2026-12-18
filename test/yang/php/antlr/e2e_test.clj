(ns yang.php.antlr.e2e-test
  "End to end on the JVM: source -> CST packet -> lowering stage -> program
   envelope -> the bundled program on each of the four VMs (the AST walker,
   the semantic, stack and register VMs). Every fixture of
   `yang.php.antlr.programs` prints the same text on all four."
  (:require
    [clojure.edn :as edn]
    [clojure.java.io :as io]
    [clojure.string :as str]
    [clojure.test :refer [deftest is testing]]
    [yang.core.uast :as u]
    [yang.php.antlr.cst :as cst]
    [yang.php.antlr.e2e-harness :as h]
    [yang.php.antlr.portable-harness :as php-h]
    [yang.php.antlr.packets :as packets]
    [yang.php.antlr.packets-p3b :as packets-p3b]
    [yang.php.antlr.permutations :as perms]
    [yang.php.antlr.phpt :as phpt]
    [yang.php.antlr.programs :as programs]
    [yang.php.antlr.programs-p3b :as p3b]
    [yang.typescript.antlr.e2e-test :as ts]
    [yin.vm :as vm]
    [yin.vm.test-utils :as tu]))


(def ^:private vms [:ast-walker :semantic :stack :register])


(defn- rendered
  "The text `fixture` prints: `:out`, then the fatal line of an `:uncaught`."
  [{:keys [out uncaught]}]
  (str out
       (when uncaught
         (str "PHP Fatal error:  Uncaught " (:class uncaught) ": " (:message uncaught)))))


(deftest ^:slow fixtures-on-every-vm-test
  (doseq [{:keys [id source] :as fixture} programs/fixtures
          :let [out (rendered fixture)]]
    (testing (name id)
      (let [results (h/run-php source)]
        (is (not (contains? results :diagnostics)) (pr-str results))
        (doseq [k vms]
          (is (= out (get results k)) (str (name id) " on " k)))))))


(deftest fixtures-on-the-walker-test
  (doseq [{:keys [id source out diag uncaught oracle]} programs/fixtures
          :let [r (h/run-raw source)]]
    (is (not= :pending oracle) (name id))
    (is (= out (h/latin1->text (:php/out r))) (name id))
    (is (= (vec diag) (mapv (juxt :errno :message) (:php/diag r))) (name id))
    (is (= uncaught (some-> (:php/uncaught r) (select-keys [:class :message])))
        (name id))))


(defn- app?
  [node op]
  (and (map? node)
       (= :application (:type node))
       (= {:type :variable, :name op} (:operator node))))


(defn- lowered-ts
  [source]
  (let [{:keys [program diagnostics]} (ts/lower-source source :bundled)]
    (assert (nil? diagnostics) (pr-str diagnostics))
    (let [{:yin/keys [batch root]} program]
      (nth batch root))))


(defn- find-path
  "Find one node while visiting each collection identity once. Lowered trees
   share subtrees; ordinary postwalk expands those shares needlessly."
  [pred tree]
  (let [seen (java.util.IdentityHashMap.)
        found (volatile! nil)]
    (letfn [(visit
              [node path]
              (when (and (nil? @found) (pred node))
                (vreset! found path))
              (when (and (nil? @found) (coll? node)
                         (not (.containsKey seen node)))
                (.put seen node true)
                (cond
                  (map? node)
                  (doseq [[k v] node :while (nil? @found)]
                    (visit v (conj path k)))

                  (sequential? node)
                  (doseq [[i v] (map-indexed vector node) :while (nil? @found)]
                    (visit v (conj path i)))

                  :else nil)))]
      (visit tree [])
      @found)))


(defn- install-php-function-export
  "Project a published JS global into PHP's function namespace before the
   source body. The caller tree contains a name reference, never donor code."
  [ast export-name]
  (let [projection (u/sexp->uast
                     (list 'cell/set! 'php.rt/functions
                           (list 'assoc
                                 '(cell/get php.rt/functions)
                                 export-name
                                 (list 'js/global-get {:js/str export-name}))))
        path (find-path #(app? % 'php/run-main) ast)]
    (assert path "PHP program has no php/run-main application")
    (update-in ast path
               (fn [node]
                 (let [body (first (:operands node))]
                   (assert (= :lambda (:type body)) "php/run-main body is not a lambda")
                   (assoc node :operands
                          [(update body :body #(u/then projection %))]))))))


(defn- run-with-ts-export
  [donor-source export-name php-source]
  (let [donor (lowered-ts donor-source)
        {:keys [ast diagnostics]} (h/lower-program php-source)
        _ (assert (nil? diagnostics) (pr-str diagnostics))
        php-ast (install-php-function-export ast export-name)
        vm0 (tu/create-vm {:modules (php-h/host-registry)})
        ;; Complete the donor first. Its global table owns the live function
        ;; cell; the caller AST below only reads the published name.
        vm1 (vm/eval vm0 donor)
        result (vm/value (vm/eval vm1 php-ast))]
    (h/render result)))


(defn- run-with-ts-global
  "Project `%foreign` into a PHP global before the unmodified source body."
  [donor-source export-name php-global php-source]
  (let [donor (lowered-ts donor-source)
        {:keys [ast diagnostics]} (h/lower-program php-source)
        _ (assert (nil? diagnostics) (pr-str diagnostics))
        global-projection (u/sexp->uast
                            (list 'php/global-store! php-global
                                  (list 'js/global-get {:js/str export-name})))
        path (find-path #(app? % 'php/run-main) ast)
        _ (assert path "PHP program has no php/run-main application")
        php-ast (update-in ast path
                           (fn [node]
                             (let [body (first (:operands node))]
                               (assert (= :lambda (:type body))
                                       "php/run-main body is not a lambda")
                               (assoc node :operands
                                      [(update body :body #(u/then global-projection %))]))))
        vm0 (tu/create-vm {:modules (php-h/host-registry)})
        vm1 (vm/eval vm0 donor)
        result (vm/value (vm/eval vm1 php-ast))]
    (h/render result)))


(deftest real-lowered-ts-export-called-from-php-test
  (testing "unmodified PHP source calls a published TS global export through yang.call"
    (is (= "4"
           (run-with-ts-export
             "globalThis.donor = (x, y) => x + y;"
             "donor"
             "<?php echo donor(1.5, 2.5);")))))


(deftest real-lowered-ts-callback-called-from-php-test
  (testing "PHP stores a foreign function cell in an array, invokes it, and keeps its identity"
    (is (= "same"
           (run-with-ts-global
             "globalThis.donor = () => { globalThis.called = true; };"
             "donor"
             "cb"
             "<?php $items = [$cb]; $items[0](); echo ($items[0] === $cb ? 'same' : 'different');")))))


(deftest real-lowered-php-callback-round-trip-test
  (testing "TS stores and calls the received PHP closure, then returns the same cell"
    (is (= "calledsame"
           (run-with-ts-export
             (str "globalThis.accept = (f) => {"
                  " globalThis.stored = f;"
                  " globalThis.stored(7);"
                  " return globalThis.stored;"
                  "};")
             "accept"
             (str "<?php $cb = function($x) {"
                  " echo 'called'; return $x + 1;"
                  "};"
                  "$returned = accept($cb);"
                  "echo ($returned === $cb ? 'same' : 'different');"))))))


(deftest packets-match-source-test
  (doseq [[id form] packets/forms
          :let [{:keys [source]} (first (filter #(= id (:id %)) programs/fixtures))]]
    (is (= form (h/packet->form (cst/parse-source source))) (name id))))


(defn- matrix-rows
  [out]
  (let [[eq sp] (str/split-lines out)
        w (count programs/matrix-values)]
    {:eq (mapv #(apply str %) (partition w eq)),
     :sp (mapv #(apply str (map {\0 "<", \1 "=", \2 ">"} %)) (partition w sp))}))


(deftest scalar-comparison-matrix-test
  (let [{:keys [eq sp]} (matrix-rows (h/run-walker programs/matrix-source))]
    (is (= programs/equal-matrix eq))
    (is (= programs/spaceship-matrix sp))
    (testing "cells reasoned from the manual, independent of the golden"
      (let [idx (zipmap programs/matrix-values (range))]
        (doseq [[a b eq? cmp] programs/known-cells
                :let [i (idx a), j (idx b)]]
          (is (= (if eq? \1 \0) (get-in eq [i j])) (str a " == " b))
          (is (= (get {-1 \<, 0 \=, 1 \>} cmp) (get-in sp [i j])) (str a " <=> " b)))))))


(deftest float-text-test
  (let [src (str "<?php\n"
                 (apply str (for [[lit] programs/float-cases]
                              (str "echo " lit ", \"|\"; var_dump(" lit ");\n"))))
        expected (str (apply str (for [[_ echo dump] programs/float-cases]
                                   (str echo "|float(" dump ")\n"))))]
    (is (= expected (h/run-walker src)))))


(deftest refusals-are-named-test
  (doseq [[source construct]
          [["<?php $a = &f();" :reference-source]
           ["<?php function f(int ...$a) {}" :typed-variadic]
           ["<?php function f(&...$a) {}" :variadic-reference]
           ["<?php $a = &new B;" :reference]
           ["<?php static $a = 1;" :static]
           ["<?php echo \"a$b[0]\";" :interpolation]
           ["<?php echo \"a$b->c\";" :interpolation]
           ["<?php echo (array)1;" :cast/array]
           ["<?php $o = new class { public $x = 1; };" :anonymous-class]]
          :when construct]
    (let [{:keys [diagnostics]} (h/run-php source)
          d (first diagnostics)]
      (is (= :yang.php/unsupported (:yang.php/diagnostic d)) source)
      (is (= construct (:construct d)) source))))


(deftest undefined-bare-constant-is-a-runtime-error-test
  (let [r (h/run-raw "<?php echo FOO; echo 'after';")]
    (is (= "" (:php/out r)))
    (is (= {:class "Error", :message "Undefined constant \"FOO\""}
           (select-keys (:php/uncaught r) [:class :message])))
    (is (= 255 (:php/status r)))
    (is (nil? (:php/fatal r)))))


(deftest constant-resolution-and-warning-handler-test
  (let [r (h/run-raw (str "<?php namespace A; const V = 'local'; "
                          "echo V, PHP_EOL === \\PHP_EOL ? 'builtin' : 'bad'; "
                          "set_error_handler(function ($n, $s) { echo $n, ':', $s; return true; }); "
                          "define('X', 1); var_dump(define('X', 2)); echo \\X;"))]
    (is (= "localbuiltin2:Constant X already definedbool(false)\n1"
           (h/latin1->text (:php/out r))))
    (is (empty? (:php/diag r)))
    (is (nil? (:php/uncaught r)))
    (is (nil? (:php/fatal r)))
    (is (= 0 (get r :php/status 0)))))


(deftest variable-variable-offset-assign-test
  (testing "P9: a variable-variable base with an offset assigns through (${$a}[0])"
    (is (= "1,20"
           (h/run-walker (str "<?php $a = \"x\"; $x = [10, 20]; $$a[0] = 1; "
                              "echo $x[0]; echo \",\"; echo $x[1];"))))))


(deftest leading-numeric-string-warns-test
  (let [r (h/run-raw "<?php echo \"5 apples\" + 1;")]
    (is (= "6" (:php/out r)))
    (is (= [{:php.diag/warning true,
             :errno 2,
             :message "A non-numeric value encountered"}]
           (:php/diag r)))
    (is (nil? (:php/uncaught r))))
  (testing "a well formed numeric string does not warn"
    (is (= [] (:php/diag (h/run-raw "<?php echo \" 5 \" + 1;"))))))


(deftest pow-fractional-refusal-test
  (testing "G-pow-frac: a fractional exponent refuses at run time, with the ledger id"
    (let [r (h/run-raw "<?php echo 2 ** 0.5;")]
      (is (= "Error" (-> r :php/uncaught :class)))
      (is (= "** with a fractional exponent is not supported yet (yang.php known gap G-pow-frac)"
             (-> r :php/uncaught :message))))))


(deftest compile-errors-are-named-test
  (doseq [[source fragment]
          [["<?php break;" "'break' not in the 'loop' or 'switch' context"]
           ["<?php function f() { while (1) { } break; }"
            "'break' not in the 'loop' or 'switch' context"]
           ["<?php while (1) { break 0; }" "'break' operator accepts only positive integers"]
           ["<?php while (1) { continue 0; }" "'continue' operator accepts only positive integers"]
           ["<?php while (1) { break 2; }" "Cannot 'break' 2 levels"]
           ["<?php while (1) { while (1) { continue 3; } }" "Cannot 'continue' 3 levels"]
           ["<?php while (1) { break; } while (1) { break 2; }" "Cannot 'break' 2 levels"]
           ["<?php $n = 1; while (1) { break $n; }" "non-integer operand"]
           ["<?php function f() {} function F() {}" "Cannot redeclare F()"]
           ["<?php function strlen() {}" "Cannot redeclare strlen()"]
           ["<?php class A { public int $x = 'bad'; }"
            "Cannot use string as default value for property A::$x of type int"]
           ["<?php class A { public static float $x = 'bad'; }"
            "Cannot use string as default value for property A::$x of type float"]
           ["<?php class A { public int $x = null; }"
            "Default value for property of type int may not be null. Use the nullable type ?int to allow null default value"]
           ["<?php class A { public int $x = 1.5; }"
            "Cannot use float as default value for property A::$x of type int"]
           ["<?php class A { public int $x = -1.5; }"
            "Cannot use float as default value for property A::$x of type int"]
           ["<?php class A { public int $x = []; }"
            "Cannot use array as default value for property A::$x of type int"]
           ["<?php class A { public array $x = 1; }"
            "Cannot use int as default value for property A::$x of type array"]
           ["<?php function f(int $x = 1.5) {}"
            "Cannot use float as default value for parameter $x of type int"]
           ["<?php function f(int $x = 'bad') {}"
            "Cannot use string as default value for parameter $x of type int"]
           ["<?php switch (1) { default: echo 1; default: echo 2; }"
            "Switch statements may only contain one default clause"]
           ["<?php switch (1): default: echo 1; case 2: break; default: echo 2; endswitch;"
            "Switch statements may only contain one default clause"]
           ["<?php function f() { switch (1) { default: break; default: break; } }"
            "Switch statements may only contain one default clause"]
           ["<?php echo $a[];" "Cannot use [] for reading"]
           ["<?php $a[] += 1;" "Cannot use [] for reading"]
           ["<?php $a[]++;" "Cannot use [] for reading"]
           ["<?php $a[] ??= 1;" "Cannot use [] for reading"]
           ["<?php echo $a[0][] ?? 1;" "Cannot use [] for reading"]
           ["<?php echo isset($a[]);" "Cannot use [] for reading"]
           ["<?php unset($a[]);" "Cannot use [] for unsetting"]]]
    (let [{:keys [diagnostics]} (h/run-php source)
          d (first diagnostics)]
      (is (= :yang.php/compile-error (:yang.php/diagnostic d)) source)
      (is (str/includes? (str (:message d)) fragment) source))))


(deftest lowering-warnings-test
  (testing "a prelude builtin lowers with no warning and runs"
    (let [{:keys [ast warnings]} (h/lower-program "<?php echo strtoupper(\"a\");")]
      (is (some? ast))
      (is (empty? warnings))
      (testing "and the call runs"
        (is (= "A" (h/run-walker "<?php echo strtoupper(\"a\");"))))))
  (testing "a unit that declares the function, or a prelude builtin, does not"
    (is (empty? (:warnings (h/lower-program
                             "<?php function strtoupper($s) { return $s; } echo STRTOUPPER(\"a\");"))))
    (is (empty? (:warnings (h/lower-program "<?php echo strlen(\"a\");"))))
    (is (empty? (:warnings (h/lower-program "<?php echo not_a_php_function(1);")))))
  (testing "continue aimed at a switch is a break and says so"
    (let [{:keys [warnings]}
          (h/lower-program "<?php for (;;) { switch (1) { case 1: continue; } break; }")]
      (is (= [:yang.php/compile-warning] (mapv :yang.php/diagnostic warnings))))
    (is (= "ab" (h/run-walker "<?php switch (1) { case 1: echo \"a\"; continue; echo \"no\"; } echo \"b\";")))))


(deftest undefined-variable-warns-test
  (let [r (h/run-raw "<?php echo $a; function f() { return $b; } echo f() ?? \"n\";")]
    (is (= "n" (:php/out r)))
    (is (= ["Undefined variable $a" "Undefined variable $b"] (mapv :message (:php/diag r))))
    (is (= [2 2] (mapv :errno (:php/diag r)))))
  (testing "isset, empty and ?? do not warn"
    (is (= [] (:php/diag (h/run-raw "<?php isset($a); empty($a); echo $a ?? 1;")))))
  (testing "a local read of an unset local warns, a static is its own slot"
    (is (= ["Undefined variable $x"]
           (mapv :message
                 (:php/diag (h/run-raw "<?php function f() { $x = 1; unset($x); return $x; } f();")))))))


(deftest error-handler-test
  (testing "the handler sees the errno and message and may take the warning"
    (let [r (h/run-raw (str "<?php function h($n, $s) { echo $n, $s, \";\"; return true; }"
                            " set_error_handler('h'); echo $u;"))]
      (is (= "2Undefined variable $u;" (:php/out r)))
      (is (= [] (:php/diag r)))))
  (testing "a handler that returns false falls through to the default sink"
    (let [r (h/run-raw (str "<?php function h($n, $s) { return false; }"
                            " set_error_handler('h'); echo $u;"))]
      (is (= ["Undefined variable $u"] (mapv :message (:php/diag r))))))
  (testing "@ silences the default sink, and error_reporting is restored"
    (let [r (h/run-raw "<?php echo @$u; echo error_reporting(); echo $w;")]
      (is (= "32767" (:php/out r)))
      (is (= ["Undefined variable $w"] (mapv :message (:php/diag r))))))
  (testing "set_error_handler answers the previous handler"
    (is (= "NULL\nstring(1) \"h\"\n"
           (h/run-walker (str "<?php function h() {} var_dump(set_error_handler('h'));"
                              " var_dump(set_error_handler(null));"))))))


(deftest stage0-enabled-fixtures-on-the-walker-test
  (doseq [{:keys [id source out diag uncaught level]} p3b/enabled
          :when (= :program level)
          :let [r (h/run-raw source)]]
    (is (= out (h/latin1->text (:php/out r))) (name id))
    (is (= (vec diag) (mapv (juxt :errno :message) (:php/diag r))) (name id))
    (is (= uncaught (some-> (:php/uncaught r) (select-keys [:class :message])))
        (name id))))


(deftest ^:slow stage0-enabled-fixtures-on-every-vm-test
  (doseq [{:keys [id source level] :as fixture} p3b/enabled
          :when (= :program level)
          :let [out (rendered fixture)]]
    (let [results (h/run-php source)]
      (is (not (contains? results :diagnostics)) (pr-str results))
      (doseq [k vms]
        (is (= out (get results k)) (str (name id) " on " k))))))


(deftest stage0-packets-match-source-test
  (doseq [[id form] packets-p3b/forms
          :let [{:keys [source]} (first (filter #(= id (:id %)) p3b/all-fixtures))]]
    (is (= form (h/packet->form (cst/parse-source source))) (name id))))


;; -----------------------------------------------------------------------------
;; S10: permutation corpus and php-src selection
;; -----------------------------------------------------------------------------

(defn- read-edn-file
  [path]
  (let [f (io/file path)]
    (when (.exists f) (edn/read-string (slurp f)))))


(defn- engine-result
  "`{:out :diag :uncaught}` of `source` on the walker, in the oracle's shape, or
   `{:refused diagnostics}` / `{:threw message}`."
  [source]
  (try
    (let [r (h/run-raw source)]
      (if (:diagnostics r)
        {:refused (mapv :message (:diagnostics r))}
        {:out (h/latin1->text (:php/out r)),
         :diag (mapv (juxt :errno :message) (:php/diag r)),
         :uncaught (some-> (:php/uncaught r) (select-keys [:class :message]))}))
    (catch Throwable t {:threw (str t)})))


(defn- run-corpus
  "Run `programs` against the recorded oracle map: `{:total :compared :mismatches}`
   where a host throw or a refusal is always a mismatch."
  [programs oracle]
  (reduce (fn [acc {:keys [id source]}]
            (let [r (engine-result source)
                  want (get oracle id)
                  bad (or (contains? r :threw) (contains? r :refused)
                          (and want (not= (update want :diag vec) (update r :diag vec))))]
              (cond-> (update acc :total inc)
                want (update :compared inc)
                bad (update :mismatches conj [id r]))))
          {:total 0, :compared 0, :mismatches []}
          programs))


(deftest permutation-corpus-quick-test
  (let [oracle (read-edn-file "test/yang/php/antlr/permutation_oracle_quick.edn")
        {:keys [total compared mismatches]} (run-corpus (perms/quick) oracle)]
    (is (= (* 2 (count perms/quick-ids)) total))
    (is (empty? mismatches) (pr-str (take 3 mismatches)))
    (when-not oracle
      (println "permutation corpus: no recorded oracle yet, ran" total "programs without comparison"))
    (when oracle
      (is (= total compared) "every quick program has a recorded oracle result"))))


(defn- full-corpus-shards
  [programs]
  (reduce (fn [shards [index program]]
            (update shards (mod index 4) conj program))
          [[] [] [] []]
          (map-indexed vector programs)))


(defn- run-full-corpus-shard
  [shard-index]
  (let [programs (perms/full)
        shards (full-corpus-shards programs)
        original-frequencies (frequencies (map :id programs))
        shard-frequencies (frequencies (map :id (mapcat identity shards)))
        oracle (read-edn-file "build/yang-php/permutation_oracle_full.edn")
        {:keys [total compared mismatches]} (run-corpus (nth shards shard-index) oracle)]
    (println "permutation corpus shard" (inc shard-index)
             "executed" total "compared" compared "missing" (- total compared)
             "mismatched" (count mismatches))
    (is (= (* 2 (count perms/full-ids)) (count programs)))
    (is (every? #(= 1 %) (vals original-frequencies)))
    (is (= original-frequencies shard-frequencies))
    (is (= (count (nth shards shard-index)) total))
    (is (empty? mismatches) (pr-str (take 3 mismatches)))))


(deftest ^:slow permutation-corpus-full-shard-1
  (run-full-corpus-shard 0))


(deftest ^:slow permutation-corpus-full-shard-2
  (run-full-corpus-shard 1))


(deftest ^:slow permutation-corpus-full-shard-3
  (run-full-corpus-shard 2))


(deftest ^:slow permutation-corpus-full-shard-4
  (run-full-corpus-shard 3))

(deftest phpt-parsing-and-matching-test
  (let [text "--TEST--\nt\n--FILE--\n<?php echo 1;\n--EXPECTF--\nint(%d) %s\n"
        sections (phpt/parse-phpt text)]
    (is (= "t" (get sections "TEST")))
    (is (= "<?php echo 1;" (get sections "FILE")))
    (is (phpt/matches-expect? sections "int(42) abc\n"))
    (is (not (phpt/matches-expect? sections "int(x) abc")))
    (is (phpt/matches-expect? (phpt/parse-phpt "--FILE--\nx\n--EXPECT--\nhi\n") "hi\n")))
  (testing "classification"
    (is (= :select (:status (phpt/classify {"FILE" "<?php function f(&$x){} f($a); echo count([]);",
                                            "EXPECT" "x"}))))
    (is (= :p4 (:needs (phpt/classify {"FILE" "<?php class A {} new A;", "EXPECT" "x"}))))
    (is (= :unsupported-surface
           (:reason (phpt/classify {"FILE" "<?php preg_match('/a/', 'a');", "EXPECT" "x"}))))
    (is (= :unknown-functions
           (:reason (phpt/classify {"FILE" "<?php mystery_fn(1);", "EXPECT" "x"}))))
    (is (= :no-expectation (:reason (phpt/classify {"FILE" "<?php echo 1;"})))))
  (testing "path predicates"
    (is (phpt/selected-path? "Zend/tests/list/list_001.phpt"))
    (is (phpt/selected-path? "ext/standard/tests/array/current_variation1.phpt"))
    (is (not (phpt/selected-path? "ext/standard/tests/strings/sprintf_basic1.phpt")))))


(defn- run-phpt-selection
  [label entries manifest]
  (let [results (for [{:keys [id source expect expectf]} entries
                      :let [r (engine-result source)]]
                  (cond
                    (:refused r) [:unsupported id]
                    (:threw r) [:fail id r]
                    (phpt/matches-expect?
                      (cond-> {} expect (assoc "EXPECT" expect) expectf (assoc "EXPECTF" expectf))
                      (str (:out r)
                           (when (:uncaught r)
                             (str "Fatal error: Uncaught " (:class (:uncaught r)) ": "
                                  (:message (:uncaught r))))))
                    [:pass id]
                    :else [:fail id r]))
        by (group-by first results)]
    (println label (count entries) "entries;"
             "pass" (count (:pass by)) "unsupported" (count (:unsupported by))
             "fail" (count (:fail by)))
    (if manifest
      (let [expected (set (mapcat :entries (:known-gaps manifest)))
            actual (set (map second (:fail by)))
            family-of (fn [feature]
                        (case feature
                          :gc-cycle-collection :gc
                          (:foreach-semantics :pass-by-reference) :foreach-by-ref
                          :unset-cv :unset-cv
                          :named-parameter-binding :named-params
                          :other))
            families [:gc :foreach-by-ref :unset-cv :named-params :other]
            id->family (into {}
                             (mapcat (fn [{:keys [feature entries]}]
                                       (map (fn [id] [id (family-of feature)]) entries)))
                             (:known-gaps manifest))
            family-counts (fn [ids]
                            (merge (zipmap families (repeat 0))
                                   (frequencies (map #(get id->family % :other) ids))))
            recorded-counts (:counts manifest)
            expected-counts
            {:gc (get recorded-counts :gc-cycle-collection 0)
             :foreach-by-ref (+ (get recorded-counts :foreach-semantics 0)
                                (get recorded-counts :pass-by-reference 0))
             :unset-cv (get recorded-counts :unset-cv 0)
             :named-params (get recorded-counts :named-parameter-binding 0)
             :other (reduce + 0 (vals (apply dissoc recorded-counts
                                             [:total :unsupported :gc-cycle-collection
                                              :foreach-semantics :pass-by-reference :unset-cv
                                              :named-parameter-binding])))}
            actual-counts (family-counts actual)
            ids (sort actual)]
        (is (= (:total (:counts manifest)) (count expected)) "manifest total is recorded")
        (is (= expected (set (keys (:descriptions manifest))))
            (str "PHPT manifest description IDs changed: " (pr-str (sort expected))))
        (is (= expected-counts actual-counts)
            (str "PHPT mismatch family counts changed; IDs: " (pr-str ids)))
        (is (= expected actual)
            (str "PHPT mismatch IDs changed; IDs: " (pr-str ids)))
        (is (= (:unsupported (:counts manifest)) (count (:unsupported by)))
            "the recorded quick-tier refusal count is stable"))
      (is (empty? (:fail by))
          (str "PHPT mismatch IDs: " (pr-str (sort (map second (:fail by)))))))))


(deftest phpt-selection-runs-test
  (if-let [sel (read-edn-file "test/yang/php/antlr/phpt_selection.edn")]
    (let [entries (remove #(or (:needs %) (:slow %)) (:entries sel))
          manifest (read-edn-file "test/yang/php/antlr/phpt_quick_mismatch_manifest.edn")]
      (is (= (:php-src-tag manifest) (:tag sel))
          "quick mismatch manifest applies to its pinned php-src selection tag")
      (if manifest
        (run-phpt-selection "php-src quick selection:" entries manifest)
        (is false "missing PHPT quick mismatch manifest")))
    (println "php-src selection: phpt_selection.edn not generated yet (run yang.php.phpt on shiva)")))


(defn- run-phpt-stress-case
  [id]
  (if-let [sel (read-edn-file "test/yang/php/antlr/phpt_selection.edn")]
    (if-let [entry (first (filter #(= id (:id %)) (:entries sel)))]
      (let [manifest (read-edn-file "test/yang/php/antlr/phpt_quick_mismatch_manifest.edn")
            gap (first (filter #(= id (:id %)) (:slow-known-gaps manifest)))]
        (is (:slow entry) (str id " must stay in the slow tier"))
        (if gap
          (let [actual (engine-result (:source entry))]
            (println "php-src recorded engine gap" id actual)
            (is (= (:expect entry) (:oracle-expect gap))
                (str id " pinned oracle expectation changed"))
            (is (= (:engine-result gap) (select-keys actual [:out :diag :uncaught]))
                (str id " engine gap result changed")))
          (run-phpt-selection (str "php-src slow stress " id ":") [entry] nil)))
      (is false (str "missing PHPT stress case " id)))
    (println "php-src selection: phpt_selection.edn not generated yet (run yang.php.phpt on shiva)")))


(deftest ^:slow phpt-gc-013-stress-test
  (run-phpt-stress-case "Zend/tests/gc_013.phpt"))


(deftest ^:slow phpt-gc-023-stress-test
  (run-phpt-stress-case "Zend/tests/gc_023.phpt"))


(deftest ^:slow phpt-bug39438-stress-test
  (run-phpt-stress-case "Zend/tests/bug39438.phpt"))


(deftest ^:slow phpt-bug40261-stress-test
  (run-phpt-stress-case "Zend/tests/bug40261.phpt"))


(deftest ^:slow phpt-bug40809-stress-test
  (run-phpt-stress-case "Zend/tests/bug40809.phpt"))


(deftest ^:slow phpt-bug44069-stress-test
  (run-phpt-stress-case "Zend/tests/bug44069.phpt"))


(deftest ^:slow phpt-bug63055-stress-test
  (run-phpt-stress-case "Zend/tests/bug63055.phpt"))


(deftest ^:slow phpt-gc-012-stress-test
  (run-phpt-stress-case "Zend/tests/gc_012.phpt"))


(deftest ^:slow phpt-bug64660-stress-test
  (run-phpt-stress-case "Zend/tests/bug64660.phpt"))


(deftest gate-fix-programs-test
  (testing "var_dump of a self-referencing array terminates with *RECURSION*"
    (let [r (engine-result "<?php $a = [1]; $a[0] = &$a; var_dump($a);")]
      (is (str/includes? (:out r) "*RECURSION*") (pr-str r))
      (is (nil? (:uncaught r)))))
  (testing "comparing two cyclic arrays is a nesting Error"
    (is (= "Nesting level too deep - recursive dependency?"
           (:out (engine-result
                   (str "<?php $a = [1]; $a[0] = &$a; $b = [1]; $b[0] = &$b;"
                        " try { var_dump($a == $b); } catch (Error $e) { echo $e->getMessage(); }"))))))
  (testing "C25: a string-key spread is refused with the named gap"
    (let [r (engine-result (:source (first (filter #(= :call-spread-string-key-gap (:id %))
                                                   p3b/all-fixtures))))]
      (is (= {:class "Error",
              :message "spread with string keys is not supported yet (yang.php known gap G-spread-string-keys)"}
             (:uncaught r)))))
  (testing "C28: a later named argument is evaluated before the unknown name is rejected"
    (is (= "SUnknown named parameter $z"
           (:out (engine-result
                   (:source (first (filter #(= :call-unknown-named-later-arg-runs (:id %))
                                           p3b/all-fixtures)))))))))
