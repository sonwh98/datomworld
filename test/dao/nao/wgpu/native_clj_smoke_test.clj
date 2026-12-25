(ns dao.nao.wgpu.native-clj-smoke-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu :as gpu]
            [dao.nao.wgpu.batch-abi :as abi]
            [dao.nao.wgpu.native :as native]
            [dao.nao.wgpu.native-jna :as jna]
            [dao.stream :as stream]
            [dao.stream.base64 :as base64]))


(defn- await-facts!
  [device collect! expected]
  (let [deadline (+ (System/nanoTime) (* 2000 1000000))]
    (loop [events []]
      (gpu/poll! device)
      (let [events (into events (collect!))
            seen (set (map :dao.nao.wgpu/event events))]
        (if (or (every? seen expected)
                (some seen [:dao.nao.wgpu/refused :dao.nao.wgpu/lost])
                (>= (System/nanoTime) deadline))
          events
          (do
            (Thread/sleep 1)
            (recur events)))))))


(defn- append!
  [device command]
  (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! device command)))))


(defn- requested-ffi-backend
  []
  (some-> (or (not-empty (System/getProperty "dao.nao.wgpu.jvm.ffi"))
              (not-empty (System/getenv "DAO_NAO_WGPU_JVM_FFI")))
          str/trim
          str/lower-case))


(defn- encode-ready-record
  []
  (let [out (java.io.ByteArrayOutputStream.)
        write-u16 (fn [v]
                    (.write out (bit-and v 0xff))
                    (.write out (bit-and (unsigned-bit-shift-right v 8) 0xff)))
        write-u32 (fn [v]
                    (dotimes [i 4]
                      (.write out (bit-and (unsigned-bit-shift-right v (* i 8)) 0xff))))
        write-u64 (fn [v]
                    (dotimes [i 8]
                      (.write out (bit-and (unsigned-bit-shift-right v (* i 8)) 0xff))))
        payload (let [p (java.io.ByteArrayOutputStream.)]
                  ;; epoch (u32) = 1
                  (.write p 1) (.write p 0) (.write p 0) (.write p 0)
                  ;; backend (u8) = 1
                  (.write p 1)
                  ;; adapter name len (u16) = 4, "mock"
                  (.write p 4) (.write p 0)
                  (.write p (.getBytes "mock" "UTF-8"))
                  ;; feature-words (16) + limits (20) + format-count (1) + external-features (1) + available-feature-words (16) = 54 bytes
                  (dotimes [_ 54] (.write p 0))
                  (.toByteArray p))]
    ;; 20-byte fact header: kind (u16) = 1, flags (u16) = 0, request (u64) = 0, epoch (u32) = 1, payload-len (u32)
    (write-u16 1)
    (write-u16 0)
    (write-u64 0)
    (write-u32 1)
    (write-u32 (alength payload))
    (.write out payload)
    (.toByteArray out)))


(deftest open-stream-init-exception-closes-and-drains-context
  (testing "exception during initial poll closes and drains acquired native context"
    (let [events (atom [])
          poll-calls (atom 0)
          stub-backend
          {:backend :stub
           :abi-version (fn [] 1)
           :open (fn [_]
                   (swap! events conj [:open 42])
                   {:rc 0 :context 42})
           :poll (fn [ctx cap]
                   (let [n (swap! poll-calls inc)]
                     (swap! events conj [:poll ctx cap n])
                     (case n
                       1 (throw (RuntimeException. "boom during initial poll"))
                       2 {:rc 8192 :records-bytes (byte-array 0)}
                       3 {:rc 0 :records-bytes (byte-array [1 2 3 4])}
                       {:rc 0 :records-bytes (byte-array 0)})))
           :close (fn [ctx]
                    (swap! events conj [:close ctx])
                    {:rc 0})
           :attach (fn [_ _] {:rc 0})
           :detach (fn [_ _] {:rc 0})
           :submit (fn [_ _] {:rc 0})}]
      (with-redefs [native/backend! (constantly stub-backend)]
        (is (thrown-with-msg? RuntimeException #"boom during initial poll"
              (native/open-stream {:identity :init-poll-fail
                                   :surfaces {}
                                   :facts {:writer (reify stream/IDaoStreamWriter
                                                     (append! [_ _] (stream/outcome-result :dao.stream/ok)))}})))
        (is (= [[:open 42]
                [:poll 42 4096 1]
                [:close 42]
                [:poll 42 4096 2]
                [:poll 42 8192 3]
                [:poll 42 8192 4]]
               @events)))))

  (testing "exception during surface attach closes and drains acquired native context"
    (let [events (atom [])
          poll-calls (atom 0)
          ready-bytes (encode-ready-record)
          stub-backend
          {:backend :stub
           :abi-version (fn [] 1)
           :open (fn [_]
                   (swap! events conj [:open 99])
                   {:rc 0 :context 99})
           :poll (fn [ctx cap]
                   (let [n (swap! poll-calls inc)]
                     (swap! events conj [:poll ctx cap n])
                     (case n
                       1 {:rc 0 :records-bytes ready-bytes}
                       2 {:rc 0 :records-bytes (byte-array [9 9])}
                       {:rc -1 :detail "retired"})))
           :close (fn [ctx]
                    (swap! events conj [:close ctx])
                    {:rc 0})
           :attach (fn [ctx _]
                     (swap! events conj [:attach ctx])
                     (throw (RuntimeException. "boom during attach")))
           :detach (fn [_ _] {:rc 0})
           :submit (fn [_ _] {:rc 0})}]
      (with-redefs [native/backend! (constantly stub-backend)]
        (is (thrown-with-msg? RuntimeException #"boom during attach"
              (native/open-stream {:identity :init-attach-fail
                                   :surfaces {:main nil}
                                   :facts {:writer (reify stream/IDaoStreamWriter
                                                     (append! [_ _] (stream/outcome-result :dao.stream/ok)))}})))
        (is (= [[:open 99]
                [:poll 99 4096 1]
                [:attach 99]
                [:close 99]
                [:poll 99 4096 2]
                [:poll 99 4096 3]]
               @events))))))


(deftest close-stream-retains-retired-context-on-drain-failure
  (testing "failed post-close drain retries polling without calling native :close twice"
    (let [events (atom [])
          observed (atom [])
          poll-calls (atom 0)
          close-calls (atom 0)
          ready-bytes (encode-ready-record)
          stub-backend
          {:backend :stub
           :abi-version (fn [] 1)
           :open (fn [_]
                   (swap! events conj [:open 77])
                   {:rc 0 :context 77})
           :poll (fn [ctx cap]
                   (let [n (swap! poll-calls inc)]
                     (swap! events conj [:poll ctx cap n])
                     (case n
                       1 {:rc 0 :records-bytes ready-bytes}
                       2 {:rc -1 :detail "transient drain poll failure"}
                       {:rc 0 :records-bytes (byte-array 0)})))
           :close (fn [ctx]
                    (swap! close-calls inc)
                    (swap! events conj [:close ctx])
                    {:rc 0})
           :attach (fn [_ _] {:rc 0})
           :detach (fn [_ _] {:rc 0})
           :submit (fn [_ _] {:rc 0})}]
      (with-redefs [native/backend! (constantly stub-backend)]
        (let [writer (reify stream/IDaoStreamWriter
                       (append!
                         [_ fact]
                         (swap! observed conj fact)
                         (stream/outcome-result :dao.stream/ok)))
              device (native/open-stream {:identity :close-drain-retry
                                          :surfaces {}
                                          :facts writer})]
          ;; First close: native :close succeeds, first retired poll fails -> transport-error
          (is (= :dao.stream/transport-error (:dao.stream/outcome (stream/close! device))))
          (is (= 1 @close-calls))
          (is (= 2 @poll-calls))
          (is (= 0 (count (filter #(= :dao.nao.wgpu/closed (:dao.nao.wgpu/event %)) @observed))))
          ;; Second close: resumes retired poll WITHOUT calling native :close again -> :ok
          (is (= :dao.stream/ok (:dao.stream/outcome (stream/close! device))))
          (is (= 1 @close-calls))
          (is (= 3 @poll-calls))
          (is (= 1 (count (filter #(= :dao.nao.wgpu/closed (:dao.nao.wgpu/event %)) @observed))))
          ;; Third close: idempotent :ok with 0 additional native calls
          (is (= :dao.stream/ok (:dao.stream/outcome (stream/close! device))))
          (is (= 1 @close-calls))
          (is (= 3 @poll-calls))
          (is (= 1 (count (filter #(= :dao.nao.wgpu/closed (:dao.nao.wgpu/event %)) @observed))))
          (is (= [[:open 77]
                  [:poll 77 4096 1]
                  [:close 77]
                  [:poll 77 4096 2]
                  [:poll 77 4096 3]]
                 @events)))))))


(deftest live-native-transport
  (let [env-lib (or (not-empty (System/getenv "JOLT_WGPU_LIBRARY"))
                    (not-empty (System/getenv "JOLT_WGPU_BATCH_LIBRARY")))
        forced-ffi (requested-ffi-backend)]
    (if-not env-lib
      (println "SKIP native CLJ WGPU smoke test: JOLT_WGPU_LIBRARY not set")
      (do
        (is (true? (native/available?))
            (str "Native WGPU library explicitly configured (" env-lib
                 ") with FFI preference " (pr-str forced-ffi)
                 ", but dao.nao.wgpu.native/available? is false"))
        (case forced-ffi
          "jna" (is (= :jna (native/ffi-backend)))
          "ffm" (is (= :ffm (native/ffi-backend)))
          nil (is (contains? #{:jna :ffm} (native/ffi-backend)))
          (is false (str "Unexpected dao.nao.wgpu.jvm.ffi value: " (pr-str forced-ffi))))
        (when (native/available?)
          (let [width 832
                height 800
                observed (atom [])
                writer (reify stream/IDaoStreamWriter
                         (append!
                           [_ fact]
                           (swap! observed conj fact)
                           (stream/outcome-result :dao.stream/ok)))
                admission {:max-fact-bytes (* 8 1024 1024) :max-diagnostic-bytes 4096}
                device (gpu/open-stream {:identity :native-smoke :surfaces {:main nil}
                                         :facts {:writer writer :admission admission}
                                         :admission admission})]
            (try
              (append! device {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/action :configure
                               :dao.nao.wgpu/slot :main :dao.nao.wgpu/generation 1 :dao.nao.wgpu/extent [width height]
                               :dao.nao.wgpu/format :rgba8unorm :dao.nao.wgpu/alpha :opaque :dao.nao.wgpu/transfer :srgb})
              (append! device {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
                               :dao.nao.wgpu/id :output :dao.nao.wgpu/kind :texture
                               :dao.nao.wgpu/format :rgba8unorm :dao.nao.wgpu/extent [width height 1]
                               :dao.nao.wgpu/usage #{:render-attachment :copy-src}
                               :dao.nao.wgpu/next-revision [1 0]})
              (append! device {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                               :dao.nao.wgpu/steps [{:kind :render :ops []
                                                     :colors [{:target {:resource :output :generation 1
                                                                        :dao.nao.wgpu/expected-revision [1 0]
                                                                        :dao.nao.wgpu/next-revision [2 0]}
                                                               :load :clear :store :store :clear [1 0 0 1]}]}]})
              (append! device {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/format :rgba8unorm
                               :dao.nao.wgpu/source {:resource :output :generation 1 :revision [2 0] :rect [0 0 width height]}})
              (let [events (await-facts! device #(first (reset-vals! observed [])) #{:dao.nao.wgpu/readback-ready})
                    fact (some #(when (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %)) %) events)]
                (is (some? fact) (pr-str events))
                (when fact
                  (let [rgba (base64/decode (:dao.nao.wgpu/data fact))]
                    (is (= (* width height 4) (bytes/length rgba)))
                    (is (= [255 0 0 255] (mapv #(bytes/get rgba %) (range 4)))))))
              (finally
                (is (= :dao.stream/ok (:dao.stream/outcome (stream/close! device))))
                (is (= :dao.nao.wgpu/closed (:dao.nao.wgpu/event (peek @observed))))
                (is (= :dao.stream/ok (:dao.stream/outcome (stream/close! device))))
                (is (= 1 (count (filter #(= :dao.nao.wgpu/closed (:dao.nao.wgpu/event %)) @observed))))))))))))


(deftest jna-transport-u32-bounds-and-zero-length
  (let [env-lib (or (not-empty (System/getenv "JOLT_WGPU_LIBRARY"))
                    (not-empty (System/getenv "JOLT_WGPU_BATCH_LIBRARY")))]
    (if-not env-lib
      (println "SKIP JNA u32 bounds test: JOLT_WGPU_LIBRARY not set")
      (let [backend (jna/load-backend env-lib)]
        (is (some? backend))
        (when backend
          (is (= 1 ((:abi-version backend))))
          (is (thrown? IllegalArgumentException ((:poll backend) 0 -1)))
          (is (thrown? IllegalArgumentException ((:poll backend) 0 (inc Integer/MAX_VALUE))))
          (is (thrown? IllegalArgumentException ((:detach backend) 0 -1)))
          (is (thrown? IllegalArgumentException ((:detach backend) 0 0x100000000)))
          (is (thrown? IllegalArgumentException ((:open backend) nil)))
          (is (neg? (:rc ((:open backend) (byte-array 0)))))
          (let [opened ((:open backend) (abi/open-descriptor [[0 0] [0 0]]))]
            (is (= 0 (:rc opened)))
            (let [ctx (:context opened)]
              (try
                (let [zero-poll ((:poll backend) ctx 0)]
                  (is (not (neg? (:rc zero-poll))))
                  (is (bytes? (:records-bytes zero-poll)))
                  (is (zero? (alength ^bytes (:records-bytes zero-poll)))))
                (finally
                  (is (= 0 (:rc ((:close backend) ctx))))
                  (loop [cap 4096
                         iters 0]
                    (when (< iters 64)
                      (let [{:keys [rc records-bytes]} ((:poll backend) ctx cap)]
                        (cond
                          (neg? rc) nil
                          (pos? rc) (recur rc (inc iters))
                          (and (bytes? records-bytes) (pos? (alength ^bytes records-bytes)))
                          (recur cap (inc iters)))))))))))))))
