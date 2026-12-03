(ns dao.stream.http.nio-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dao.stream :as stream]
            [dao.stream.http :as http]
            [dao.stream.http.nio :as nio]
            [dao.stream.ringbuffer :as ring])
  (:import [java.net Socket]
           [java.nio.charset StandardCharsets]))


(defn- medium
  []
  (:dao.stream/handle (ring/create! {:dao.stream/type :dao.stream/ringbuffer
                                     :dao.stream.ringbuffer/capacity 16})))


(defn- fixture
  [options]
  (let [ingress (medium)
        egress (medium)
        boundary (http/make-boundary
                   {:ingress {:dao.stream/handle ingress :dao.stream/surface #{:writer}}
                    :ingress-admission {:retention :evict-oldest :capacity 16
                                        :value-domain :portable-values :lifetime :outlives-boundary}
                    :egress {:dao.stream/handle egress :dao.stream/surface #{:reader}}
                    :http/max-open 4 :http/max-body-bytes 1024})]
    {:ingress ingress :egress egress :server (nio/listen! boundary options)
     :cursor (atom (:dao.stream/cursor (stream/cursor ingress stream/anchor-oldest)))}))


(defn- event!
  [{:keys [ingress cursor]}]
  (loop [tries 300]
    (let [result (stream/next ingress @cursor)]
      (if (= :dao.stream/ok (:dao.stream/outcome result))
        (do (reset! cursor (:dao.stream/cursor result)) (:dao.stream/value result))
        (when (pos? tries)
          (Thread/sleep 10)
          (recur (dec tries)))))))


(defn- connect
  [{:keys [server]}]
  (doto (Socket. "127.0.0.1" (:http.nio/port server)) (.setSoTimeout 3000)))


(defn- send!
  [^Socket socket s]
  (.write (.getOutputStream socket) (.getBytes ^String s StandardCharsets/UTF_8)))


(defn- response
  [^Socket socket]
  (String. (.readAllBytes (.getInputStream socket)) StandardCharsets/UTF_8))


(defn- effect!
  [{:keys [egress]} request effect fields]
  (stream/append! egress (assoc fields :http/exchange (:http/exchange request)
                                :http/effect effect)))


(deftest half-closed-sse
  (let [{:keys [server] :as f} (fixture {:wire-limits {:max-work-bytes 5}})]
    (try
      (with-open [socket (connect f)]
        (send! socket "GET /events?name=x HTTP/1.1\r\nHo")
        (send! socket "st: localhost\r\n\r\nGET /ignored HTTP/1.1\r\nHost: localhost\r\n\r\n")
        (.shutdownOutput socket)
        (let [request (event! f)]
          (is (= [:http/request :get "/events" "name=x"]
                 ((juxt :http/event :http/method :http/path :http/query) request)))
          (effect! f request :http/head {:http/status 200
                                         :http/headers {"content-type" "text/event-stream"}})
          (effect! f request :http/chunk {:http/body ""})
          (effect! f request :http/chunk {:http/body "data: hi\n\n"})
          (effect! f request :http/end {})
          (let [wire (response socket)]
            (is (str/starts-with? wire "HTTP/1.1 200 "))
            (is (str/includes? wire "transfer-encoding: chunked\r\n"))
            (is (str/ends-with? wire "a\r\ndata: hi\n\n\r\n0\r\n\r\n")))
          (is (= {:http/exchange (:http/exchange request) :http/event :http/ended}
                 (event! f)))))
      (finally (nio/stop-listening! server)))))


(deftest refuses-malformed-requests
  (let [{:keys [server] :as f} (fixture {})]
    (try
      (with-open [socket (connect f)]
        (send! socket "GET / HTTP/1.1\r\n\r\n")
        (is (str/starts-with? (response socket) "HTTP/1.1 400 "))
        (is (= :dao.stream/blocked
               (:dao.stream/outcome (stream/next (:ingress f) @(:cursor f))))))
      (finally (nio/stop-listening! server)))))


(deftest write-backpressure-and-shutdown
  (let [{:keys [server] :as f} (fixture {:max-write-bytes 128})]
    (try
      (with-open [socket (connect f)]
        (send! socket "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n")
        (let [request (event! f)]
          (is (= :http/request (:http/event request)))
          (effect! f request :http/head {:http/status 200})
          (effect! f request :http/chunk {:http/body (apply str (repeat 129 "x"))})
          (is (= :http/closed (:http/event (event! f))))
          (is (not (str/includes? (response socket) "xxx")))))
      (with-open [socket (connect f)]
        (send! socket "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n")
        (let [request (event! f)]
          (is (= :http/request (:http/event request)))
          (nio/stop-listening! server)
          (is (= {:http/exchange (:http/exchange request) :http/event :http/closed}
                 (event! f)))
          (is (= "" (response socket)))
          (is (false? (.isAlive ^Thread (:http.nio/thread server))))))
      (finally (nio/stop-listening! server)))))
