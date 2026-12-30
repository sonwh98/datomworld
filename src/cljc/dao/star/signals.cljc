(ns dao.star.signals
  "Decode a request's client signals from an `:http/request` event
   (docs/design/dao.star.md, Signals).

   Missing, malformed and non-map inputs answer `{}`. GET and DELETE
   carry signals in the query parameter, other methods in the JSON body."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.host.text :as text]
            #?@(:cljd [["dart:convert" :as convert]
                       ["dart:core" :as dart]])
            #?@(:cljd []
                :clj [[clojure.data.json :as json]])))


#?(:cljd
   (defn- dart-json->clj
     [value]
     (cond
       (dart/is? value dart/Map)
       (into {}
             (map (fn [entry]
                    [(keyword (key entry)) (dart-json->clj (val entry))]))
             value)
       (dart/is? value dart/List) (mapv dart-json->clj value)
       :else value)))


(defn- parse-json
  [s]
  #?(:cljd (dart-json->clj (convert/jsonDecode s))
     :clj (json/read-str s :key-fn keyword)
     :cljs (js->clj (js/JSON.parse s) :keywordize-keys true)))


(defn- url-decode
  [s]
  #?(:cljd (dart/Uri.decodeQueryComponent s)
     :clj (java.net.URLDecoder/decode ^String s "UTF-8")
     :cljs (js/decodeURIComponent (str/replace s "+" " "))))


(defn- body-text
  [body]
  (cond (string? body) body
        (bytes/bytes? body) (text/utf8-decode body)
        :else nil))


(defn- query-param
  [query k]
  (when (string? query)
    (some (fn [pair]
            (let [[name value] (str/split pair #"=" 2)]
              (when (= k name) (or value ""))))
          (str/split query #"&"))))


(defn decode
  "The signals map of request `event`, or `{}`."
  [event]
  (try
    (let [raw (if (contains? #{:get :delete} (:http/method event))
                (some-> (query-param (:http/query event) "datastar") url-decode)
                (body-text (:http/body event)))
          parsed (when (and (string? raw) (not (empty? raw))) (parse-json raw))]
      (if (map? parsed) parsed {}))
    (catch #?(:cljd Object :clj Throwable :cljs :default) _
      {})))
