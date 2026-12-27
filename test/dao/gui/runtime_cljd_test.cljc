(ns dao.gui.runtime-cljd-test
  (:require
    [clojure.test :refer [deftest is testing]]
    [yang.gui :as gui-compiler]
    [dao.gui.runtime :as runtime]))


;; Regression for the :cljd catch-all in dao.gui.runtime/do-compile: the
;; guard must catch ex-info (cljd.core/ExceptionInfo) and any other thrown
;; object, so the catch type is Object and :cljd precedes :clj. Before the
;; fix the re-entrant mutation ex-info escaped the guard on Dart instead of
;; reaching :on-error / the recovery compile.

#?(:cljd
   (deftest on-error-receives-ex-info-on-cljd
     (testing "ex-info thrown by the root is routed to :on-error, not escaping"
       (let [errors (atom [])
             scheduler-calls (atom [])
             _ (runtime/create-runtime
                 {:root-form (fn [] (throw (ex-info "boom" {:why :test})))
                  :atoms []
                  :scheduler (fn [task] (swap! scheduler-calls conj task))
                  :consumer (fn [_ops])
                  :on-error (fn [e] (swap! errors conj e))})]
         ((first @scheduler-calls))
         (is (= 1 (count @errors)))
         (is (= "boom" (ex-message (first @errors))))))
     (testing "without :on-error the ex-info bubbles out of the scheduled task"
       (let [scheduler-calls (atom [])
             _ (runtime/create-runtime
                 {:root-form (fn [] (throw (ex-info "boom" {:why :test})))
                  :atoms []
                  :scheduler (fn [task] (swap! scheduler-calls conj task))
                  :consumer (fn [_ops])})]
         (is (thrown-with-msg? Object #"boom"
               ((first @scheduler-calls))))))))


#?(:cljd
   (deftest re-entrant-mutation-ex-info-caught-and-recovery-on-cljd
     (testing
       "a compile-time mutation's ex-info is caught; one follow-up compile is queued"
       (let [a (atom 0)
             scheduler-calls (atom [])
             renders (atom [])
             errors (atom [])
             mutate-once? (atom true)
             _ (runtime/create-runtime
                 {:root-form
                  (fn []
                    (when @mutate-once? (reset! mutate-once? false) (reset! a 1))
                    (swap! renders conj (gui-compiler/read-atom a))
                    [:rect {:width (gui-compiler/read-atom a), :height 10}])
                  :atoms [a]
                  :scheduler (fn [task] (swap! scheduler-calls conj task))
                  :consumer (fn [_ops])
                  :on-error (fn [e] (swap! errors conj e))})]
         (is (= 1 (count @scheduler-calls)))
         ((first @scheduler-calls))
         (is (= 1 (count @errors)))
         (is (= 2 (count @scheduler-calls))
             "a follow-up compile should be queued for the compile-time mutation")
         (when (= 2 (count @scheduler-calls))
           ((second @scheduler-calls))
           (is (= [1] @renders)
               "the follow-up compile should render the updated atom value"))))))
