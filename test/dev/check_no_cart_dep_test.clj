(ns dev.check-no-cart-dep-test
  "Unit tests for the static zero-`dao.star.cart*` dependency gate (Gate 16 / M4)."
  (:require [check-no-cart-dep :as gate]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]])
  (:import [java.io File]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))


(defn- delete-tree!
  [^File dir]
  (when (.exists dir)
    (doseq [^File f (reverse (file-seq dir))]
      (.delete f))))


(defn- with-temp-repo
  "Create a temp directory populated with {relative-path content}, run (f dir),
   and clean up afterwards."
  [files f]
  (let [dir (.toFile (Files/createTempDirectory "no-cart-gate-test" (make-array FileAttribute 0)))]
    (try
      (.mkdirs (io/file dir "src"))
      (.mkdirs (io/file dir "test"))
      (doseq [[rel content] files]
        (let [target (io/file dir rel)]
          (.mkdirs (.getParentFile target))
          (spit target content)))
      (f (.getPath dir))
      (finally
        (delete-tree! dir)))))


(deftest direct-and-transitive-cart-deps-fail
  (testing "Direct dependency from protected dao.star namespace fails"
    (with-temp-repo
      {"src/dao/star/clean.clj" "(ns dao.star.clean (:require [dao.star.cart :as cart]))"}
      (fn [root]
        (let [ex (try (gate/check! root) nil (catch clojure.lang.ExceptionInfo e e))]
          (is (some? ex))
          (is (some #(= ["dao.star.clean" "dao.star.cart"] (:path %))
                    (:violations (ex-data ex))))))))

  (testing "Transitive dependency through non-protected helper fails"
    (with-temp-repo
      {"src/datomworld/demo/earth_moon/app.clj" "(ns datomworld.demo.earth-moon.app (:require [helper.mid :as m]))"
       "src/helper/mid.clj" "(ns helper.mid (:require [dao.star.cart.core :as c]))"
       "src/dao/star/cart/core.clj" "(ns dao.star.cart.core)"}
      (fn [root]
        (let [ex (try (gate/check! root) nil (catch clojure.lang.ExceptionInfo e e))]
          (is (some? ex))
          (is (some #(= ["datomworld.demo.earth-moon.app" "helper.mid" "dao.star.cart.core"]
                        (:path %))
                    (:violations (ex-data ex))))))))

  (testing "Hyphenated dao.star.cart-* namespace is also caught"
    (with-temp-repo
      {"src/dao/star/foo.clj" "(ns dao.star.foo (:require [dao.star.cart-legacy :as c]))"}
      (fn [root]
        (let [ex (try (gate/check! root) nil (catch clojure.lang.ExceptionInfo e e))]
          (is (some? ex))
          (is (some #(= ["dao.star.foo" "dao.star.cart-legacy"] (:path %))
                    (:violations (ex-data ex)))))))))


(deftest reader-conditionals-prefix-lists-and-demo-scripts
  (testing "#?@ splicing into (:require ...) is caught on the matching target"
    (with-temp-repo
      {"src/dao/star/spliced.cljc"
       "(ns dao.star.spliced
          (:require [clojure.string :as str]
                    #?@(:cljs [[dao.star.cart :as cart]])))"}
      (fn [root]
        (let [ex (try (gate/check! root) nil (catch clojure.lang.ExceptionInfo e e))
              vs (:violations (ex-data ex))]
          (is (some? ex))
          (is (= #{:cljs} (set (map :target vs))))
          (is (= [["dao.star.spliced" "dao.star.cart"]] (mapv :path vs)))))))

  (testing "Prefix lists in (:require ...) are expanded and caught"
    (with-temp-repo
      {"src/dao/gui/panel.clj"
       "(ns dao.gui.panel (:require (dao.star [cart :as c])))"}
      (fn [root]
        (let [ex (try (gate/check! root) nil (catch clojure.lang.ExceptionInfo e e))]
          (is (some? ex))
          (is (some #(= ["dao.gui.panel" "dao.star.cart"] (:path %))
                    (:violations (ex-data ex))))))))

  (testing "Top-level (require ...) in demo/ script is caught"
    (with-temp-repo
      {"demo/earth_moon.clj"
       "(require '[dao.star.cart :as cart])
        (println :hi)"}
      (fn [root]
        (let [ex (try (gate/check! root) nil (catch clojure.lang.ExceptionInfo e e))]
          (is (some? ex))
          (is (some #(= ["demo.earth-moon" "dao.star.cart"] (:path %))
                    (:violations (ex-data ex))))))))

  (testing "Jolt supports #{:jolt :clj} with exact branch-order precedence"
    (with-temp-repo
      {"src/dao/star/jolt_first.cljc"
       "(ns dao.star.jolt-first
          (:require #?(:jolt [clojure.string :as str]
                       :clj [dao.star.cart :as cart])))"}
      (fn [root]
        (let [ex (try (gate/check! root) nil (catch clojure.lang.ExceptionInfo e e))
              targets (set (map :target (:violations (ex-data ex))))]
          (is (some? ex))
          (is (= #{:clj} targets)
              ":jolt arm before :clj arm shields :jolt while :clj hits :clj"))))
    (with-temp-repo
      {"src/dao/star/clj_first.cljc"
       "(ns dao.star.clj-first
          (:require #?(:clj [dao.star.cart :as cart]
                       :jolt [clojure.string :as str])))"}
      (fn [root]
        (let [ex (try (gate/check! root) nil (catch clojure.lang.ExceptionInfo e e))
              targets (set (map :target (:violations (ex-data ex))))]
          (is (some? ex))
          (is (= #{:clj :jolt} targets)
              ":clj arm before :jolt arm catches :jolt as well as :clj")))))

  (testing "ClojureDart target reader uses #{:cljd} independently of :clj host arm"
    (with-temp-repo
      {"src/dao/star/cljd_target.cljc"
       "(ns dao.star.cljd-target
          (:require #?(:clj [clojure.string]
                       :cljd [dao.star.cart]
                       :default [clojure.string])))"}
      (fn [root]
        (let [ex (try (gate/check! root) nil (catch clojure.lang.ExceptionInfo e e))
              targets (set (map :target (:violations (ex-data ex))))]
          (is (some? ex))
          (is (= #{:cljd} targets)
              "target :cljd must select :cljd arm even when :clj appears first"))))))


(deftest per-target-graph-isolation-and-cart-self-exclusion
  (testing "Incompatible cross-runtime edges do not trigger false positives"
    (with-temp-repo
      {"src/dao/star/browser.cljs" "(ns dao.star.browser (:require [shared.bridge :as b]))"
       "src/shared/bridge.cljs" "(ns shared.bridge)"
       "src/shared/bridge.clj" "(ns shared.bridge (:require [dao.star.cart :as c]))"}
      (fn [root]
        (let [res (gate/check! root)]
          (is (map? res))
          (is (every? #(empty? (:violations %)) (:targets res)))))))

  (testing "dao.star.cart* namespaces are allowed to depend on dao.star.cart*"
    (with-temp-repo
      {"src/dao/star/cart/host.cljs" "(ns dao.star.cart.host (:require [dao.star.cart :as c]))"
       "test/dao/star/cart/host_test.clj" "(ns dao.star.cart.host-test (:require [dao.star.cart :as c]))"}
      (fn [root]
        (let [res (gate/check! root)]
          (is (map? res))
          (is (every? #(empty? (:violations %)) (:targets res))))))))


(deftest fail-closed-on-malformed-source-and-missing-roots
  (testing "Malformed source file throws instead of silently skipping"
    (with-temp-repo
      {"src/dao/star/broken.clj" "(ns dao.star.broken (:require [unclosed"}
      (fn [root]
        (is (thrown? clojure.lang.ExceptionInfo (gate/check! root))))))

  (testing "Missing required src/ or test/ root throws"
    (let [dir (.toFile (Files/createTempDirectory "no-cart-missing-root" (make-array FileAttribute 0)))]
      (try
        (.mkdirs (io/file dir "src"))
        (is (thrown? clojure.lang.ExceptionInfo (gate/check! (.getPath dir))))
        (finally
          (delete-tree! dir))))))


(deftest live-repository-passes-zero-cart-gate
  (let [res (gate/check! ".")]
    (is (= 4 (count (:targets res))))
    (is (every? #(empty? (:violations %)) (:targets res)))
    (is (pos? (:protected res)))))
