(ns dao.star.standalone-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dao.star.driver-test :as fixture]
            [dao.star.standalone :as standalone]
            [dao.stream.http :as http]
            [dao.stream.http.nio :as nio]
            [dao.stream.http.wire :as wire])
  (:import [java.net InetSocketAddress]
           [java.nio ByteBuffer]
           [java.nio.channels SocketChannel]
           [java.nio.charset StandardCharsets]))


(deftest single-owner-turns
  (let [{:keys [boundary step! stop!]}
        (standalone/assemble {:program fixture/counter-program
                              :begin-fn identity
                              :project-fn fixture/project
                              :subscribe-expired-fn (constantly "data: expired\n\n")})
        request! (fn [request]
                   (let [response (atom [])]
                     (http/accept!
                       boundary request
                       {:head! (fn [status headers] (swap! response conj [status headers]) true)
                        :write! (fn [payload] (swap! response conj payload) true)
                        :end! (fn [] (swap! response conj :end) true)
                        :close! (fn [] nil)})
                     response))
        turn! (fn [now] (step! now) (http/egress-step boundary))]
    (try
      (let [begin (request! {:method :get :path "/"})]
        (turn! 1)
        (turn! 2)
        (let [token (second @begin)
              subscription (request! {:method :get :path (str "/s/" token)})
              expired (request! {:method :get :path "/s/unknown"})]
          (turn! 3)
          (is (= :end (peek @begin)))
          (is (= "data: expired\n\n" (second @expired)))
          (is (= "text/event-stream" (get-in @subscription [0 1 "content-type"])))
          (let [action (request! {:method :post :path (str "/k/" token)
                                  :body "{\"inc\":3}"})]
            (turn! 4)
            (is (= :end (peek @action)))
            (is (re-find #">3</div>" (peek @subscription))))))
      (finally (stop!)))))


(deftest single-owner-nio-turns
  (let [{:keys [boundary step! stop!]}
        (standalone/assemble {:program fixture/counter-program
                              :begin-fn identity
                              :project-fn fixture/project
                              :subscribe-expired-fn (constantly "data: expired\n\n")
                              :step-budget 1})
        server (nio/listen-stepped! boundary {})]
    (try
      (with-open [client (SocketChannel/open (InetSocketAddress. "127.0.0.1"
                                                                 (int (:http.nio/port server))))]
        (let [request (ByteBuffer/wrap (.getBytes "GET /s/unknown HTTP/1.1\r\nHost: localhost\r\n\r\n"
                                                  StandardCharsets/UTF_8))
              response (ByteBuffer/allocate 4096)
              start (System/nanoTime)]
          (while (.hasRemaining request) (.write client request))
          (.configureBlocking client false)
          (loop []
            (nio/step! server)
            (let [elapsed-ms (quot (- (System/nanoTime) start) 1000000)]
              (step! elapsed-ms)
              (cond
                (= -1 (.read client response))
                (let [body (String. (.array response) 0 (.position response)
                                    StandardCharsets/UTF_8)]
                  (is (str/starts-with? body "HTTP/1.1 200 "))
                  (is (str/ends-with? body "data: expired\n\n\r\n0\r\n\r\n")))

                (>= elapsed-ms 3000)
                (is false "Timed out waiting for the stepped HTTP response")

                :else (do (Thread/sleep 1) (recur)))))))
      (finally (stop!)))
    (is (not (.isOpen ^java.nio.channels.ServerSocketChannel (:http.nio/server server))))
    (nio/step! server)))


(deftest response-head-capacity
  (doseq [[method headers] [[:get {"X-Test" "  é😀  " "Connection" "upgrade"}]
                            [:head {"Content-Length" "200"}]]]
    (let [[_ head] (wire/encode-head method 200 headers)
          size (alength ^bytes head)]
      (is (nil? (wire/encode-head method 200 headers {:max-bytes (dec size)})))
      (let [[_ bounded] (wire/encode-head method 200 headers {:max-bytes size})]
        (is (= (seq head) (seq bounded)))))))


(deftest standalone-validates-step-budget
  (is (thrown-with-msg?
        clojure.lang.ExceptionInfo #"step-budget must be a positive integer"
        (standalone/assemble {:program fixture/counter-program
                              :begin-fn identity
                              :project-fn fixture/project
                              :subscribe-expired-fn (constantly "data: expired\n\n")
                              :step-budget 0}))))
