(ns dao.stream.http.wire
  "Pure, single-exchange HTTP/1.1 framing over host bytes."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.host.text :as text]))


(def ^:private defaults
  {:allowed-methods #{"GET" "HEAD" "POST" "PUT" "DELETE" "OPTIONS" "PATCH" "TRACE" "CONNECT"}
   :max-target-bytes 8192
   :max-head-bytes 16384
   :max-body-bytes 1048576
   :max-wire-bytes 2097152
   :max-chunk-line-bytes 1024
   :max-suffix-bytes 16384
   :max-work-bytes 65536})


(defn- token?
  [s]
  (and (string? s) (re-matches #"[!#$%&'*+.^_`|~0-9A-Za-z-]+" s)))


(defn parser
  "Initialize a parser. Byte limits are inclusive. The work limit is positive."
  ([] (parser {}))
  ([limits]
   (let [limits (merge defaults limits)]
     (when-not (and (set? (:allowed-methods limits))
                    (every? token? (:allowed-methods limits))
                    (every? (fn [k]
                              (let [n (get limits k)]
                                (and (integer? n) (<= 0 n 9007199254740991))))
                            (keys (dissoc defaults :allowed-methods)))
                    (pos? (:max-work-bytes limits)))
       (throw (ex-info "Invalid HTTP parser limits" {})))
     {:limits limits :phase :request-line :line [] :head-bytes 0
      :wire-bytes 0 :suffix-bytes 0 :spaces 0 :target-bytes 0
      :headers {} :body []})))


(defn- trim-ows
  [s]
  (str/replace s #"^[ \t]+|[ \t]+$" ""))


(defn- ascii-lower
  [s]
  (text/units->string
    (mapv (fn [i]
            (let [u (text/code-unit s i)]
              (if (<= 65 u 90) (+ u 32) u)))
          (range (text/unit-count s)))))


(defn- field-value?
  [s]
  (and (string? s)
       (every? (fn [u] (or (= 9 u) (<= 32 u 126) (<= 160 u 55295) (<= 57344 u)))
               (text/code-points s))))


(defn- bounded-number
  "Parse prevalidated digits, returning nil on overflow."
  [s radix limit]
  (loop [i 0 n 0]
    (if (= i (count s))
      n
      (let [u (text/code-unit s i)
            digit (cond (<= 48 u 57) (- u 48)
                        (<= 65 u 70) (- u 55)
                        :else (- u 87))]
        (when (and (<= digit limit) (<= n (quot (- limit digit) radix)))
          (recur (inc i) (+ (* n radix) digit)))))))


(defn- ipv4?
  [s]
  (let [parts (str/split s #"\." -1)]
    (and (= 4 (count parts))
         (every? #(and (re-matches #"0|[1-9][0-9]{0,2}" %)
                       (some? (bounded-number % 10 255)))
                 parts))))


(defn- ipv6?
  [s]
  (let [s (if-let [[_ prefix tail] (re-matches #"(.*:)([0-9]+\.[0-9.]+)" s)]
            (when (ipv4? tail) (str prefix "0:0"))
            s)]
    (when s
      (let [sides (str/split s #"::" -1)
            groups (mapcat #(if (empty? %) [] (str/split % #":" -1)) sides)]
        (and (every? #(re-matches #"[0-9A-Fa-f]{1,4}" %) groups)
             (case (count sides)
               1 (= 8 (count groups))
               2 (< (count groups) 8)
               false))))))


(defn- host?
  [s]
  (and s
       (or (and (re-matches #"[A-Za-z0-9._~!$&'()*+;=%-]+(?::[0-9]+)?" s)
                (not (re-find #"%" (str/replace s #"%[0-9A-Fa-f]{2}" ""))))
           (when-let [[_ literal] (re-matches #"\[([^\]]+)\](?::[0-9]+)?" s)]
             (or (ipv6? literal)
                 (re-matches #"[vV][0-9A-Fa-f]+\.[A-Za-z0-9._~!$&'()*+;=:-]+" literal))))))


(defn- refuse
  [s status]
  {:phase :refused :limits (:limits s) :status status})


(defn- request-line
  [s line]
  (let [[_ method target version] (re-matches #"([^ ]+) ([^ ]+) ([^ ]+)" line)]
    (cond
      (or (not (token? method))
          (not (re-matches #"/[!-~]*" (or target "")))
          (str/includes? target "#")) (refuse s 400)
      (not (re-matches #"HTTP/[0-9]\.[0-9]" version)) (refuse s 400)
      (not= version "HTTP/1.1") (refuse s 505)
      (not (contains? (get-in s [:limits :allowed-methods]) method)) (refuse s 501)
      :else (let [[path query] (str/split target #"\?" 2)]
              (assoc s :phase :headers :method (keyword (ascii-lower method))
                     :path path :query query)))))


(def ^:private singletons
  #{"host" "content-length" "transfer-encoding" "content-type" "authorization"})


(defn- header
  [s line]
  (let [[_ name value] (re-matches #"([^:]+):([\s\S]*)" line)]
    (if (and (token? name) (field-value? value))
      (let [name (ascii-lower name)
            old (get-in s [:headers name])
            value (trim-ows value)]
        (if (and old (contains? singletons name))
          (refuse s 400)
          (assoc-in s [:headers name]
                    (if old (str old (if (= name "cookie") "; " ", ") value) value))))
      (refuse s 400))))


(defn- finish-head
  [s]
  (let [{:strs [host content-length transfer-encoding expect]} (:headers s)
        limit (min (get-in s [:limits :max-body-bytes])
                   (- (get-in s [:limits :max-wire-bytes]) (:wire-bytes s)))
        length (when (and content-length (re-matches #"[0-9]+" content-length))
                 (bounded-number content-length 10 limit))]
    (cond
      (or (not (host? host))
          (and content-length transfer-encoding)
          (and transfer-encoding (not= "chunked" (ascii-lower transfer-encoding)))
          (and content-length (not (re-matches #"[0-9]+" content-length)))) (refuse s 400)
      (and content-length (nil? length)) (refuse s 413)
      (and expect (not= "100-continue" (ascii-lower expect))) (refuse s 417)
      :else (assoc s :continue? (some? expect)
                   :phase (cond transfer-encoding :chunk-size
                                (and length (pos? length)) :fixed
                                :else :complete)
                   :remaining length))))


(def ^:private chunk-line-pattern
  #"([0-9A-Fa-f]+)(?:[ \t]*;[ \t]*[!#$%&'*+.^_`|~0-9A-Za-z-]+(?:[ \t]*=[ \t]*(?:[!#$%&'*+.^_`|~0-9A-Za-z-]+|\"(?:[\t !#-\[\]-~]|\\[\t -~])*\"))?)*")


(defn- chunk-size
  [s line]
  (if-let [[_ digits] (re-matches chunk-line-pattern line)]
    (let [remaining (bounded-number digits 16 (- (get-in s [:limits :max-body-bytes])
                                                 (count (:body s))))]
      (cond
        (nil? remaining) (refuse s 413)
        (zero? remaining) (assoc s :phase :trailers)
        :else (assoc s :phase :chunk-body :remaining remaining)))
    (refuse s 400)))


(defn- finish-line
  [s]
  (let [line (try
               (text/utf8-decode (bytes/from-vector (:line s)))
               (catch #?(:cljd Object :clj Exception :cljs :default) _ nil))
        s (assoc s :line [] :cr? false)]
    (if (nil? line)
      (refuse s 400)
      (case (:phase s)
        :request-line (request-line s line)
        :headers (if (empty? line) (finish-head s) (header s line))
        :chunk-size (chunk-size s line)
        :chunk-crlf (if (empty? line) (assoc s :phase :chunk-size) (refuse s 400))
        :trailers (if (empty? line) (assoc s :phase :complete) (refuse s 400))))))


(defn- line-byte
  [s b]
  (cond
    (:cr? s) (if (= b 10) (finish-line s) (refuse s 400))
    (= b 13) (assoc s :cr? true)
    (= b 10) (refuse s 400)
    (#{:chunk-crlf :trailers} (:phase s)) (refuse s 400)
    :else
    (let [s (cond
              (not= :request-line (:phase s)) s
              (= 32 b) (update s :spaces inc)
              (= 1 (:spaces s)) (update s :target-bytes inc)
              :else s)]
      (cond
        (> (:target-bytes s) (get-in s [:limits :max-target-bytes])) (refuse s 414)
        (and (= :chunk-size (:phase s))
             (>= (count (:line s)) (get-in s [:limits :max-chunk-line-bytes]))) (refuse s 400)
        :else (update s :line conj b)))))


(defn- step-byte
  [s b]
  (let [phase (:phase s)
        head? (#{:request-line :headers} phase)
        s (cond-> (update s :wire-bytes inc) head? (update :head-bytes inc))]
    (cond
      (> (:head-bytes s) (get-in s [:limits :max-head-bytes])) (refuse s 431)
      (> (:wire-bytes s) (get-in s [:limits :max-wire-bytes])) (refuse s 413)
      (#{:fixed :chunk-body} phase)
      (let [s (-> s (update :body conj b) (update :remaining dec))]
        (if (zero? (:remaining s))
          (assoc s :phase (if (= :fixed phase) :complete :chunk-crlf))
          s))
      :else (line-byte s b))))


(defn- discard
  [s n]
  (let [remaining (- (get-in s [:limits :max-suffix-bytes]) (:suffix-bytes s))]
    (if (> n remaining)
      (assoc s :phase :overflow)
      (update s :suffix-bytes + n))))


(defn feed
  "Consume host bytes and return [state result]. A result map has :outcome
   (:complete, :refused, :discarded, or :overflow). :request holds the seam
   request at completion, and :status holds a refusal status. A result with
   :continue? requests an interim 100 write before processing the rest of
   that result. An interim-only result has no :outcome.

   :consumed in the returned state is the next offset in chunk. If a work
   turn ends early, call the three-argument form with that offset and the
   same chunk. Completion accounts for the entire suffix without reading it."
  ([state chunk] (feed state chunk 0))
  ([state chunk start]
   (let [n (bytes/length chunk)
         budget (get-in state [:limits :max-work-bytes])]
     (when-not (and (integer? start) (<= 0 start n))
       (throw (ex-info "Invalid HTTP feed offset" {:offset start})))
     (loop [s state i start continue? false]
       (let [phase (:phase s)]
         (cond
           (= :refused phase)
           [(assoc s :consumed n)
            (cond-> {:outcome :refused :status (:status s)} continue? (assoc :continue? true))]

           (= :complete phase)
           (let [request (when-not (= :complete (:phase state))
                           (cond-> (select-keys s [:method :path :headers])
                             (seq (:query s)) (assoc :query (:query s))
                             (seq (:body s)) (assoc :body (bytes/from-vector (:body s)))))
                 s (discard (select-keys s [:phase :limits :suffix-bytes]) (- n i))]
             [(assoc s :consumed n)
              (cond-> {:outcome (cond (= :overflow (:phase s)) :overflow
                                      request :complete
                                      :else :discarded)}
                request (assoc :request request)
                continue? (assoc :continue? true))])

           (= :overflow phase) [(assoc s :consumed n) {:outcome :overflow}]

           (or (= i n) (= (- i start) budget))
           [(assoc s :consumed i) (when continue? {:continue? true})]

           :else
           (let [s (step-byte s (bytes/get chunk i))]
             (recur (dissoc s :continue?) (inc i) (or continue? (:continue? s))))))))))


(defn- invalid-response
  [reason]
  (throw (ex-info "Invalid HTTP response framing" {:reason reason})))


(defn- response-fields
  [headers]
  (reduce (fn [fields [name value]]
            (when-not (and (token? name) (field-value? value)
                           (not (str/includes? value "\t")))
              (invalid-response :invalid-field))
            (let [name (ascii-lower name)]
              (when (and (contains? #{"content-length" "transfer-encoding"} name)
                         (contains? fields name))
                (invalid-response :duplicate-framing))
              (update fields name (fnil conj []) (trim-ows value))))
          (sorted-map) headers))


(defn- utf8-size
  [s]
  (reduce (fn [n cp]
            (+ n (cond (< cp 128) 1 (< cp 2048) 2 (< cp 65536) 3 :else 4)))
          0 (text/code-points s)))


(defn- head-size
  [fields]
  ;; HTTP version, three status digits, spaces, and both CRLFs.
  (reduce (fn [n [name values]]
            (reduce (fn [n value] (+ n (count name) 4 (utf8-size value)))
                    n values))
          17 fields))


(defn encode-head
  "Return [framer bytes] for a final response. Invalid framing throws ex-info.
   Method is the request keyword (or its uppercase wire spelling). Returns nil if the
   encoded head exceeds the optional :max-bytes limit."
  ([method status headers] (encode-head method status headers {}))
  ([method status headers {:keys [max-bytes]}]
   (when-not (and (integer? status) (<= 200 status 599))
     (invalid-response :invalid-status))
   (let [fields (response-fields headers)
         length (first (get fields "content-length"))
         coding (first (get fields "transfer-encoding"))
         remaining (when (and length (re-matches #"[0-9]+" length))
                     (bounded-number length 10 9007199254740991))
         bodyless? (or (#{:head "HEAD"} method) (#{204 205 304} status))
         mode (cond bodyless? :bodyless length :fixed :else :chunked)]
     (when (or (and length coding)
               (and length (nil? remaining))
               (and coding (not= "chunked" (ascii-lower coding))))
       (invalid-response :invalid-framing))
     (let [fields (cond-> (assoc fields "connection" ["close"])
                    bodyless? (dissoc "content-length" "transfer-encoding")
                    (= mode :chunked) (assoc "transfer-encoding" ["chunked"]))]
       (when (or (nil? max-bytes) (<= (head-size fields) max-bytes))
         [{:mode mode :remaining remaining}
          (text/utf8-encode
            (str "HTTP/1.1 " status " \r\n"
                 (apply str (for [[name values] fields value values]
                              (str name ": " value "\r\n")))
                 "\r\n"))])))))


(defn- hex-size
  [n]
  (loop [n n digits ()]
    (let [digits (conj digits (subs "0123456789abcdef" (mod n 16) (inc (mod n 16))))
          rest (quot n 16)]
      (if (zero? rest) (apply str digits) (recur rest digits)))))


(defn encode-chunk
  "Return [framer bytes] for a UTF-8 string or host byte payload.
   Empty writes return nil bytes. Invalid framing throws ex-info."
  [framer payload]
  (when (= :ended (:mode framer))
    (invalid-response :already-ended))
  (let [payload (if (string? payload) (text/utf8-encode payload) payload)
        n (bytes/length payload)]
    (if (zero? n)
      [framer nil]
      (case (:mode framer)
        :bodyless (invalid-response :bodyless-write)
        :fixed (let [remaining (- (:remaining framer) n)]
                 (when (neg? remaining) (invalid-response :length-overflow))
                 [(assoc framer :remaining remaining) (bytes/slice payload 0 n)])
        :chunked (let [prefix (text/utf8-encode (str (hex-size n) "\r\n"))
                       suffix (text/utf8-encode "\r\n")
                       p (bytes/length prefix)
                       out (bytes/alloc (+ p n 2))]
                   (bytes/copy! prefix 0 out 0 p)
                   (bytes/copy! payload 0 out p n)
                   (bytes/copy! suffix 0 out (+ p n) 2)
                   [framer out])))))


(defn encode-end
  "Return [ended-framer bytes]. Only chunked responses emit a terminator."
  [framer]
  (let [{:keys [mode remaining]} framer]
    (when (= :ended mode) (invalid-response :already-ended))
    (when (and (= :fixed mode) (pos? remaining))
      (invalid-response :premature-end))
    [{:mode :ended} (when (= :chunked mode) (text/utf8-encode "0\r\n\r\n"))]))
