(ns dao.stream.http.wire-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.host.text :as text]
            [dao.stream.http.wire :as wire]))


(defn- feed-text
  [state s]
  (wire/feed state (text/utf8-encode s)))


(defn- parse-request
  ([s] (parse-request {} s))
  ([limits s] (second (feed-text (wire/parser limits) s))))


(def ^:private get-head "GET / HTTP/1.1\r\nHost: example.org\r\n")
(def ^:private post-head "POST / HTTP/1.1\r\nHost: example.org\r\n")


(deftest incremental-requests
  (doseq [framing ["Content-Length: 3\r\n\r\né!"
                   "Transfer-Encoding: CHUNKED\r\n\r\n2;foo=\"bar\"\r\né\r\n1\r\n!\r\n0\r\n\r\n"]]
    (let [data (text/utf8-encode
                 (str "POST /a%2Fb?q=x?y HTTP/1.1\r\nHost: [::1]:8080\r\n"
                      "Cookie: a=1\r\ncookie: b=2\r\nX-Test: one\r\nx-test:\ttwo \r\n"
                      framing))
          n (bytes/length data)]
      (doseq [split (range n)]
        (let [[state before] (wire/feed (wire/parser) (bytes/slice data 0 split))
              [_ after] (wire/feed state (bytes/slice data split n))]
          (is (nil? before))
          (is (= :complete (:outcome after)))
          (is (= {:method :post :path "/a%2Fb" :query "q=x?y"}
                 (select-keys (:request after) [:method :path :query])))
          (is (= "a=1; b=2" (get-in after [:request :headers "cookie"])))
          (is (= "one, two" (get-in after [:request :headers "x-test"])))
          (is (= [195 169 33] (bytes/to-vector (get-in after [:request :body])))))))))


(deftest request-line-and-host
  (doseq [[line status] [["GET / HTTP/1.0" 505] ["GET / HTTP/2.0" 505]
                         ["GET / nonsense" 400] ["FOO / HTTP/1.1" 501]
                         ["G@T / HTTP/1.1" 400] ["GET  / HTTP/1.1" 400]
                         ["GET http://x/ HTTP/1.1" 400] ["GET /#x HTTP/1.1" 400]
                         ["GET /é HTTP/1.1" 400] ["OPTIONS * HTTP/1.1" 400]]]
    (is (= status (:status (parse-request (str line "\r\nHost: x\r\n\r\n")))) line))
  (is (= :complete (:outcome (parse-request {:allowed-methods #{"FOO"}}
                                            "FOO / HTTP/1.1\r\nHost: x\r\n\r\n"))))
  (is (= 501 (:status (parse-request {:allowed-methods #{"POST"}} (str get-head "\r\n")))))
  (doseq [host ["x:123" "[::ffff:192.0.2.1]" "[v1.a:b]" "a%2Db"]]
    (is (= :complete (:outcome (parse-request (str "GET / HTTP/1.1\r\nHost: " host "\r\n\r\n"))))))
  (doseq [host ["" "a b" "a,b" "a@b" "x:" "[1:2]" "[:::1]" "[::ffff:999.0.2.1]" "x%"]]
    (is (= 400 (:status (parse-request (str "GET / HTTP/1.1\r\nHost: " host "\r\n\r\n")))) host))
  (is (= 400 (:status (parse-request "GET / HTTP/1.1\r\n\r\n")))))


(deftest malformed-framing
  (doseq [suffix ["Host: x\r\n\r\n" "Content-Length: 0\r\ncontent-length: 0\r\n\r\n"
                  "Transfer-Encoding: chunked\r\ntransfer-encoding: chunked\r\n\r\n"
                  "Content-Type: a\r\ncontent-type: b\r\n\r\n"
                  "Authorization: a\r\nauthorization: b\r\n\r\n"
                  "Content-Length: 0\r\nTransfer-Encoding: chunked\r\n\r\n"
                  "Content-Length: +1\r\n\r\n" "Content-Length: 1, 1\r\n\r\n"
                  "Transfer-Encoding: gzip, chunked\r\n\r\n"
                  "X : a\r\n\r\n" " x: a\r\n\r\n" "X: a\u0000b\r\n\r\n"
                  "X: a\nb" "X: a\rb"]]
    (is (= 400 (:status (parse-request (str get-head suffix)))) suffix))
  (let [[s _] (feed-text (wire/parser) (str get-head "X: "))]
    (is (= 400 (:status (second (wire/feed s (bytes/from-vector [255 13 10])))))))
  (doseq [body ["x\r\n" "1\r\naX" "1\r\na\rX" "0\r\nX: a\r\n\r\n"
                "1;=bad\r\n" "1;name=\"unterminated\r\n"]]
    (is (= 400 (:status (parse-request (str post-head "Transfer-Encoding: chunked\r\n\r\n" body)))))))


(deftest expectations
  (let [head (str post-head "Expect: 100-ConTinue\r\nContent-Length: 1\r\n\r\n")
        [s interim] (feed-text (wire/parser) head)
        [_ complete] (feed-text s "x")]
    (is (= {:continue? true} interim))
    (is (= :complete (:outcome complete)))
    (is (nil? (:continue? complete)))
    (is (= true (:continue? (parse-request (str head "x"))))))
  (is (= 417 (:status (parse-request (str post-head "Expect: other\r\nContent-Length: 1\r\n\r\n")))))
  (is (= 413 (:status (parse-request {:max-body-bytes 0}
                                     (str post-head "Expect: 100-continue\r\nContent-Length: 1\r\n\r\n"))))))


(deftest limits-and-suffix
  (let [request (str get-head "\r\n")
        n (count request)]
    (is (= :complete (:outcome (parse-request {:max-target-bytes 1 :max-head-bytes n
                                               :max-wire-bytes n} request))))
    (is (= 431 (:status (parse-request {:max-head-bytes (dec n)} request))))
    (is (= 413 (:status (parse-request {:max-wire-bytes (dec n)} request))))
    (is (= 414 (:status (parse-request {:max-target-bytes 2} "GET /ab"))))
    (let [[s complete] (feed-text (wire/parser {:max-suffix-bytes 4}) (str request "GE"))
          [s discarded] (feed-text s "T ")]
      (is (= :complete (:outcome complete)))
      (is (= :discarded (:outcome discarded)))
      (is (= :overflow (:outcome (second (feed-text s "/"))))))
    (is (= :overflow (:outcome (parse-request {:max-suffix-bytes 0} (str request request)))))
    (let [data (text/utf8-encode request)
          [s result] (wire/feed (wire/parser {:max-work-bytes 1}) data)]
      (is (= 1 (:consumed s)))
      (is (nil? result))
      (is (= :complete
             (loop [s s]
               (let [[s result] (wire/feed s data (:consumed s))]
                 (if result (:outcome result) (recur s))))))))
  (let [head (str post-head "Transfer-Encoding: chunked\r\n\r\n")]
    (is (= 400 (:status (parse-request {:max-chunk-line-bytes 2} (str head "000")))))
    (is (= 413 (:status (parse-request {:max-body-bytes 1} (str head "1\r\nx\r\n1\r\n")))))
    (is (= 413 (:status (parse-request {:max-wire-bytes (+ (count head) 6)}
                                       (str head "1\r\nx\r\n0\r\n\r\n"))))))
  (is (= 413 (:status (parse-request (str post-head "Content-Length: 999999999999999999999\r\n\r\n"))))))


(defn- response-error
  [f]
  (try (f) nil
       (catch #?(:cljd Object :clj Exception :cljs :default) e
         (:reason (ex-data e)))))


(deftest response-chunked
  (let [[framer head] (wire/encode-head :get 599 {"CONNECTION" "keep-alive" "Connection" "upgrade"})
        [same empty-write] (wire/encode-chunk framer "")
        [framer chunk] (wire/encode-chunk framer "é")
        [ended end] (wire/encode-end framer)]
    (is (= "HTTP/1.1 599 \r\nconnection: close\r\ntransfer-encoding: chunked\r\n\r\n"
           (text/utf8-decode head)))
    (is (= framer same))
    (is (nil? empty-write))
    (is (= "2\r\né\r\n" (text/utf8-decode chunk)))
    (is (= "0\r\n\r\n" (text/utf8-decode end)))
    (is (= :already-ended (response-error #(wire/encode-end ended))))
    (is (= :already-ended (response-error #(wire/encode-chunk ended ""))))))


(deftest response-fixed-and-bodyless
  (let [[framer head] (wire/encode-head :get 200 {"Content-Length" "2"})
        [full out] (wire/encode-chunk framer (bytes/from-vector [0 255]))]
    (is (str/includes? (text/utf8-decode head) "content-length: 2\r\n"))
    (is (= [0 255] (bytes/to-vector out)))
    (is (= :premature-end (response-error #(wire/encode-end framer))))
    (is (= :length-overflow (response-error #(wire/encode-chunk full "x"))))
    (is (nil? (second (wire/encode-end full)))))
  (doseq [[method status] [[:get 204] [:get 205] [:get 304] [:head 200]]
          headers [{"Content-Length" "12"} {"Transfer-Encoding" "chunked"}]]
    (let [[framer head] (wire/encode-head method status headers)]
      (is (not (re-find #"content-length|transfer-encoding" (text/utf8-decode head))))
      (is (= :bodyless-write (response-error #(wire/encode-chunk framer "x"))))
      (is (nil? (second (wire/encode-chunk framer (bytes/from-vector [])))))
      (is (nil? (second (wire/encode-end framer)))))))


(deftest invalid-response-heads
  (doseq [status [101 199 600 "200"]]
    (is (= :invalid-status (response-error #(wire/encode-head :get status {})))))
  (doseq [headers [{"X Bad" "v"} {"x" "a\r\nb"} {"x" "a\tb"} {"x" "a\u007fb"}]]
    (is (= :invalid-field (response-error #(wire/encode-head :get 200 headers)))))
  (doseq [headers [{"Content-Length" "1" "content-length" "1"}
                   {"Transfer-Encoding" "chunked" "transfer-encoding" "chunked"}]]
    (is (= :duplicate-framing (response-error #(wire/encode-head :get 200 headers)))))
  (doseq [headers [{"Content-Length" "-1"} {"Content-Length" "9007199254740992"}
                   {"Transfer-Encoding" "gzip"} {"Content-Length" "1" "Transfer-Encoding" "chunked"}]]
    (is (= :invalid-framing (response-error #(wire/encode-head :get 200 headers))))))
