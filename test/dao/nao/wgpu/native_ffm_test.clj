(ns dao.nao.wgpu.native-ffm-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.nao.wgpu.batch-abi :as abi]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.native-ffm :as ffm]))


(defn- ffm-enabled?
  []
  (try
    (let [linker-cls (Class/forName "java.lang.foreign.Linker")
          native-linker (.getMethod linker-cls "nativeLinker" (into-array Class []))]
      (some? (.invoke native-linker nil (object-array 0))))
    (catch Throwable _
      false)))


(deftest load-backend-unavailable-returns-nil
  (testing "nil or missing library path returns nil cleanly"
    (is (nil? (ffm/load-backend nil)))
    (is (nil? (ffm/load-backend "")))
    (is (nil? (ffm/load-backend "/nonexistent/path/libjolt_wgpu.dylib"))))
  (testing "when FFM is disabled on this JVM, load-backend returns nil cleanly"
    (when-not (ffm-enabled?)
      (let [lib (or (System/getenv "JOLT_WGPU_LIBRARY")
                    (System/getenv "JOLT_WGPU_BATCH_LIBRARY"))]
        (when lib
          (is (nil? (ffm/load-backend lib))))))))


(deftest live-metal-ffm-transport
  (let [lib (or (System/getenv "JOLT_WGPU_LIBRARY")
                (System/getenv "JOLT_WGPU_BATCH_LIBRARY"))]
    (if (and (ffm-enabled?) lib)
      (let [backend (ffm/load-backend lib)]
        (is (some? backend))
        (when backend
          (is (= :ffm (:backend backend)))
          (is (= 1 ((:abi-version backend))))
          (is (string? ((:last-error backend))))
          (testing "u32 bounds and zero-length slices"
            (is (thrown? IllegalArgumentException ((:poll backend) 0 -1)))
            (is (thrown? IllegalArgumentException ((:poll backend) 0 (inc Integer/MAX_VALUE))))
            (is (thrown? IllegalArgumentException ((:detach backend) 0 -1)))
            (is (thrown? IllegalArgumentException ((:detach backend) 0 0x100000000)))
            (is (thrown? IllegalArgumentException ((:open backend) nil)))
            (is (neg? (:rc ((:open backend) (byte-array 0))))))
          (let [opened ((:open backend) (abi/open-descriptor [[0 0] [0 0]]))]
            (is (= 0 (:rc opened)))
            (is (integer? (:context opened)))
            (is (not (zero? (:context opened))))
            (let [ctx (:context opened)]
              (try
                (let [zero-poll ((:poll backend) ctx 0)]
                  (is (not (neg? (:rc zero-poll))))
                  (is (bytes? (:records-bytes zero-poll)))
                  (is (zero? (alength ^bytes (:records-bytes zero-poll)))))
                (let [polled ((:poll backend) ctx 4096)]
                  (is (zero? (:rc polled)))
                  (is (bytes? (:records-bytes polled)))
                  (is (pos? (alength ^bytes (:records-bytes polled))))
                  (let [recs (abi/records (:records-bytes polled))
                        state (boundary/open :ffm-test 1)
                        events (mapcat #(abi/evidence state {} %) recs)]
                    (is (seq recs))
                    (is (some #(= :dao.nao.wgpu/ready (:dao.nao.wgpu/event %)) events))))
                (finally
                  (let [closed ((:close backend) ctx)]
                    (is (= 0 (:rc closed)))
                    (when (= 0 (:rc closed))
                      (loop [cap 4096
                             iters 0]
                        (when (< iters 64)
                          (let [{:keys [rc records-bytes]} ((:poll backend) ctx cap)]
                            (cond
                              (neg? rc) nil
                              (pos? rc) (recur rc (inc iters))
                              (and (bytes? records-bytes) (pos? (alength ^bytes records-bytes)))
                              (recur cap (inc iters))))))))))))))
      (println "SKIP native FFM test: FFM or JOLT_WGPU_LIBRARY unavailable"))))
