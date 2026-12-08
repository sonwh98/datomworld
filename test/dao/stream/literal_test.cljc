(ns dao.stream.literal-test
  (:require #?(:cljs [cljs.reader :as edn]
               :default [clojure.edn :as edn])
            [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.jing.cbor :as cbor]
            [dao.stream :as stream]
            [dao.stream.literal :as literal]))


(defn- host-read
  [text]
  #?(:cljd (binding [*data-readers* (merge *data-readers* literal/readers)]
             (edn/read-string text))
     :default (edn/read-string {:readers literal/readers} text)))


(defn- read-reference
  [text]
  #?(:cljd (first (host-read (str "[" text "]")))
     :default (host-read text)))


(defn- error-data
  [f]
  (try
    (f)
    nil
    (catch #?(:cljd Object :clj Exception :default :default) e
      (ex-data e))))


(defn- invalid-data
  [cause path]
  {:dao.stream.literal/error :invalid-payload
   :dao.stream.literal/cause cause
   :dao.stream.literal/path path})


(deftest reader-and-classification
  (doseq [[text payload kind]
          [["#dao/stream :app/events" :app/events :keyword-ref]
           ["#dao/stream {:dao.stream/type :app/log}"
            {:dao.stream/type :app/log} :creation-spec]
           ["#dao/stream {:dao.stream/type :app/log :dao.stream/identity \"log\"}"
            {:dao.stream/type :app/log :dao.stream/identity "log"} :descriptor]
           ["#dao/stream {:flow/ref :app/events}" {:flow/ref :app/events} :extension-map]
           ["#dao/stream {}" {} :extension-map]]]
    (let [read-literal (if (= kind :keyword-ref) read-reference host-read)
          lit (read-literal text)]
      (is (= {:dao.stream.literal/value payload} lit (literal/stream-literal payload)))
      (is (literal/stream-literal? lit))
      (is (= kind (literal/classify lit)))
      (is (= lit (read-literal (literal/pr-literal lit))))))
  (doseq [x [nil :app/events [] {}
             {:dao.stream.literal/value :events}
             {:dao.stream.literal/value :app/events :other/key true}]]
    (is (false? (literal/stream-literal? x)))
    (is (= :invalid-payload
           (:dao.stream.literal/error (error-data #(literal/classify x))))))
  (doseq [[x cause] [[(with-meta (literal/stream-literal :app/a) {:a 1}) :metadata]
                     [{:dao.stream.literal/value nil} :expected-keyword-or-qualified-map]]]
    (is (false? (literal/stream-literal? x)))
    (doseq [f [literal/classify literal/pr-literal]]
      (is (= (invalid-data cause []) (error-data #(f x)))))))


(deftest payload-validation
  (doseq [x [nil true false 7 "ref" 'ref [] '() #{}]]
    (is (= (invalid-data :expected-keyword-or-qualified-map [])
           (error-data #(literal/stream-literal x)))))
  (doseq [[x cause path]
          [[:events :unqualified-reference []]
           [{:key 1} :invalid-key [:key]]
           [{1 true} :invalid-key [1]]
           [{:app/data [{:key 1}]} :invalid-key [:app/data 0 :key]]
           [{:app/data (list {:key 1})} :invalid-key [:app/data 0 :key]]
           [{:app/data #{{:key 1}}} :invalid-key [:app/data 0 :key]]
           [(with-meta {} {:app/meta true}) :metadata []]
           [{:app/data [(with-meta 'a {:app/meta true})]} :metadata [:app/data 0]]
           [{:app/data [(atom 1)]} :non-inert [:app/data 0]]
           [{:app/data (list identity)} :non-inert [:app/data 0]]
           [{:app/data #{(atom 1)}} :non-inert [:app/data 0]]
           [{:app/data (bytes/from-vector [1 2])} :non-inert [:app/data]]
           [{:app/data (map inc [1])} :non-inert [:app/data]]
           [{:app/data (symbol "two tokens")} :non-inert [:app/data]]]]
    (is (= (invalid-data cause path) (error-data #(literal/stream-literal x)))))
  (let [expected (invalid-data :unqualified-reference [])]
    (is (= expected (select-keys (error-data #(read-reference "#dao/stream :events"))
                                 (keys expected)))))
  (let [n (dec cbor/max-depth)
        nested (reduce (fn [x _] [x]) nil (range n))]
    (is (= (invalid-data :non-inert (into [:app/data] (repeat n 0)))
           (error-data #(literal/stream-literal {:app/data nested})))))
  (doseq [x [{} [] '(1) #{1}]]
    (is (= (invalid-data :metadata [:app/data])
           (error-data #(literal/stream-literal {:app/data (with-meta x {})})))))
  (doseq [[text cause path]
          [["#dao/stream []" :expected-keyword-or-qualified-map []]
           ["#dao/stream {:app/data {:key 1}}" :invalid-key [:app/data :key]]
           ["#dao/stream {:app/data #inst \"2020-01-01T00:00:00.000Z\"}" :non-inert [:app/data]]
           ["#dao/stream {:app/data #uuid \"00000000-0000-0000-0000-000000000001\"}"
            :non-inert [:app/data]]]]
    (let [expected (invalid-data cause path)]
      ;; cljs.reader adds its own context to the tag callback's ex-data.
      (is (= expected (select-keys (error-data #(host-read text)) (keys expected))))))
  #?(:cljd nil
     :cljs nil
     :default
     (do
       (is (= (invalid-data :expected-keyword-or-qualified-map [])
              (error-data #(literal/stream-literal \x))))
       (is (= (invalid-data :non-inert [:app/data])
              (error-data #(literal/stream-literal {:app/data \x}))))))
  #?(:cljd nil
     :jolt nil
     :clj (doseq [x [#"x" (Object.)]]
            (is (= (invalid-data :non-inert [:app/data])
                   (error-data #(literal/stream-literal {:app/data x})))))))


(deftest non-finite-numbers
  (doseq [token ["##Inf" "##-Inf" "##NaN"]]
    (let [expected (invalid-data :non-inert [:app/data])
          x (first (host-read (str "[" token "]")))
          text (str "#dao/stream {:app/data " token "}")]
      (is (= expected (error-data #(literal/stream-literal {:app/data x}))))
      (is (= expected (select-keys (error-data #(host-read text)) (keys expected)))))))


(deftest envelope-partitioning
  (let [options {:strip-namespaces #{"dao.stream.flow"} :strip-keys #{:dao.stream/anchor}}
        ext {:dao.stream.flow/mode :open
             :dao.stream.flow/port :in
             :dao.stream/anchor :dao.stream/newest}
        creation {:dao.stream/type :dao.stream/ringbuffer
                  :dao.stream.ringbuffer/capacity 256}
        descriptor (assoc creation :dao.stream/identity "log")
        create-parts (literal/partition-keys (merge creation ext) options)
        attach-parts (literal/partition-keys (merge descriptor ext) options)]
    (is (= {:envelope creation :stripped ext} create-parts))
    (is (= {:envelope descriptor :stripped ext} attach-parts))
    (is (stream/valid-creation-spec? (:envelope create-parts)))
    (is (stream/valid-descriptor? (:envelope attach-parts)))
    (is (= {:envelope {} :stripped {}} (literal/partition-keys {} options)))
    (is (= {:envelope creation :stripped {}} (literal/partition-keys creation {})))
    (is (= {:envelope creation :stripped {}} (literal/partition-keys creation nil)))
    (is (= (invalid-data :expected-keyword-or-qualified-map [])
           (error-data #(literal/partition-keys [] options))))))


(deftest canonical-formatting
  (let [members [1000 "a" false nil :kw 'example/sym
                 [1] {:app/z 3 :a/long 4} #{2 1}]
        escaped "quote\" slash\\ tab\t newline\n return\r backspace\b formfeed\f"
        entries [[:app/z escaped] [:a/long [{:app/set (into #{} members)} 1.25]]]
        lit (literal/stream-literal #?(:cljd (into {} entries)
                                       :default (into (array-map) entries)))
        reversed-lit (literal/stream-literal
                       (assoc-in #?(:cljd (into {} (reverse entries))
                                    :default (into (array-map) (reverse entries)))
                                 [:a/long 0 :app/set] (into #{} (reverse members))))
        printed (literal/pr-literal lit)]
    (is (= printed (literal/pr-literal reversed-lit)))
    (is (= lit (host-read printed))))
  (is (= "#dao/stream {:a/long #{1000 \"a\" false nil} :app/z 1}"
         (literal/pr-literal (literal/stream-literal
                               {:app/z 1 :a/long #{nil false "a" 1000}}))))
  (let [lit (literal/stream-literal {:app/list (list true nil {:app/x 1})})
        printed (literal/pr-literal lit)]
    (is (= "#dao/stream {:app/list (true nil {:app/x 1})}" printed))
    #?(:jolt (is (= (invalid-data :metadata [:app/list])
                    (error-data #(host-read printed))))
       :default (is (= lit (host-read printed))))))


#?(:cljd nil
   :jolt nil
   :clj
   (deftest native-edn-numbers
     (let [lit (literal/stream-literal
                 {:app/numbers [9223372036854775808N 1.25M 2/3 1.25]})]
       (is (= lit (host-read (literal/pr-literal lit)))))))
