(ns dao.stream.http.node-test
  (:require ["node:net" :as net]
            [clojure.string :as str]
            [cljs.test :refer-macros [async deftest is]]
            [dao.stream :as stream]
            [dao.stream.http :as http]
            [dao.stream.http.node :as node]
            [dao.stream.ringbuffer :as ring]))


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
    (.then (node/listen! boundary options)
           (fn [server]
             {:server server :ingress ingress :egress egress
              :cursor (atom (:dao.stream/cursor (stream/cursor ingress stream/anchor-oldest)))}))))


(defn- event!
  [{:keys [ingress cursor]}]
  (js/Promise.
    (fn [resolve reject]
      (letfn [(poll
                [tries]
                (let [result (stream/next ingress @cursor)]
                  (cond
                    (= :dao.stream/ok (:dao.stream/outcome result))
                    (do (reset! cursor (:dao.stream/cursor result))
                        (resolve (:dao.stream/value result)))
                    (pos? tries) (js/setTimeout #(poll (dec tries)) 10)
                    :else (reject (js/Error. "Timed out waiting for ingress")))))]
        (poll 300)))))


(defn- connect
  [{:keys [server]}]
  (let [socket (net/createConnection #js {:host "127.0.0.1" :port (:http.node/port server)})
        data (atom "")
        response (js/Promise.
                   (fn [resolve reject]
                     (.setEncoding socket "utf8")
                     (.on socket "data" #(swap! data str %))
                     (.on socket "error" reject)
                     (.on socket "close" #(resolve @data))))]
    ;; Keep a socket error handled while the test is waiting on ingress.
    (.catch response (fn [_] nil))
    {:socket socket :response response}))


(defn- effect!
  [{:keys [egress]} request effect fields]
  (stream/append! egress (assoc fields :http/exchange (:http/exchange request)
                                :http/effect effect)))


(defn- run-case!
  [done options run]
  (-> (fixture options)
      (.then (fn [{:keys [server] :as f}]
               (-> (.then (js/Promise.resolve) #(run f))
                   (.finally #(node/stop-listening! server)))))
      (.catch #(is false (str %)))
      (.finally done)))


(def ^:private get-request "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n")


(deftest half-closed-sse
  (async done
         (run-case!
           done {:wire-limits {:max-work-bytes 5}}
           (fn [f]
             (let [{:keys [socket response]} (connect f)]
               (.write socket "GET /events?name=x HTTP/1.1\r\nHo")
               (.end socket (str "st: localhost\r\n\r\n" get-request))
               (-> (event! f)
                   (.then (fn [request]
                            (is (= [:http/request :get "/events" "name=x"]
                                   ((juxt :http/event :http/method :http/path :http/query) request)))
                            (effect! f request :http/head {:http/status 200
                                                           :http/headers {"content-type" "text/event-stream"}})
                            (effect! f request :http/chunk {:http/body ""})
                            (effect! f request :http/chunk {:http/body "data: hi\n\n"})
                            (effect! f request :http/end {})
                            (.then (event! f)
                                   #(is (= {:http/exchange (:http/exchange request) :http/event :http/ended}
                                           %)))))
                   (.then (fn [] response))
                   (.then (fn [wire]
                            (is (str/starts-with? wire "HTTP/1.1 200 "))
                            (is (str/includes? wire "transfer-encoding: chunked\r\n"))
                            (is (str/ends-with? wire "a\r\ndata: hi\n\n\r\n0\r\n\r\n"))))))))))


(deftest refuses-malformed-requests
  (async done
         (run-case!
           done {}
           (fn [f]
             (let [{:keys [socket response]} (connect f)]
               (.write socket "GET / HTTP/1.1\r\n\r\n")
               (.then response
                      (fn [wire]
                        (is (str/starts-with? wire "HTTP/1.1 400 "))
                        (is (= :dao.stream/blocked
                               (:dao.stream/outcome (stream/next (:ingress f) @(:cursor f))))))))))))


(deftest write-backpressure-and-shutdown
  (async done
         (run-case!
           done {:max-write-bytes 128}
           (fn [{:keys [server] :as f}]
             (let [{:keys [socket response]} (connect f)]
               (.write socket get-request)
               (-> (event! f)
                   (.then (fn [request]
                            (is (= :http/request (:http/event request)))
                            (effect! f request :http/head {:http/status 200})
                            (effect! f request :http/chunk {:http/body (apply str (repeat 129 "x"))})
                            (event! f)))
                   (.then (fn [terminal]
                            (is (= :http/closed (:http/event terminal)))
                            response))
                   (.then (fn [wire]
                            (is (not (str/includes? wire "xxx")))
                            (let [{:keys [socket response]} (connect f)]
                              (.write socket get-request)
                              (-> (event! f)
                                  (.then (fn [request]
                                           (is (= :http/request (:http/event request)))
                                           (-> (node/stop-listening! server)
                                               (.then (fn [] (event! f)))
                                               (.then #(is (= {:http/exchange (:http/exchange request)
                                                               :http/event :http/closed}
                                                              %))))))
                                  (.then (fn [] response))
                                  (.then #(is (= "" %)))
                                  (.then #(is (false? (.-listening ^js (:http.node/server server)))))))))))))))
