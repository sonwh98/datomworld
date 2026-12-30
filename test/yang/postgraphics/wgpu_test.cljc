(ns yang.postgraphics.wgpu-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.postgraphics.uast :as uast]
            [yang.postgraphics.wgpu :as gpu]
            [yang.postgraphics.wgpu.shaders.source :as source]
            [yang.postgraphics.wgpu.uast :as wgpu-uast]))


(def x {:type :param :name :heat})
(def half-value {:type :constant :name :half})
(def heat {:type :call :op :mix :args [x half-value half-value]})


(defn fixture
  [body]
  (let [graph {:stage :fragment :inputs [{:name :heat :type :f32 :uniform false}]
               :constants [{:name :half :type :f32 :value 0.5}]
               :outputs [{:name :out :type :f32}] :bodies {:out body}
               :fields [] :textures [] :functions {}}
        addr (jing/segment-key graph)]
    [{:status :admitted :graph graph
      :key {:graph addr :stage :fragment :uniformity {:out :varying}
            :constants {:half {:type :f32 :value 0.5}}}}
     {:entry :material :manifest :hash/generator :approved [addr :hash/generator]
      :attribute-signature [[:heat :f32 false]] :precision :f32 :features #{} :layout []}]))


(defn- eval-scalar-expr
  [env expression]
  (let [expr (str/trim expression)
        [_ mx my mz] (re-matches #"mix\(([a-zA-Z0-9_]+), ([a-zA-Z0-9_]+), ([a-zA-Z0-9_]+)\)" expr)
        [_ a op b] (re-matches #"\(?([a-zA-Z0-9_]+) ([+*]) ([a-zA-Z0-9_]+)\)?" expr)
        [_ fname idx-var] (re-matches #"([a-zA-Z0-9_]+)\[u32\(([a-zA-Z0-9_]+)\)\]" expr)]
    (cond
      mx (+ (* (env mx) (- 1.0 (env mz))) (* (env my) (env mz)))
      a ((if (= op "+") + *) (env a) (env b))
      fname (env (str fname "[" (env idx-var) "]"))
      (= expr "0.5f") 0.5
      :else (env expr))))


(defn- run-scalar-lines
  [lines env]
  (loop [i 0
         env env]
    (if (>= i (count lines))
      env
      (let [line (str/trim (nth lines i))]
        (cond
          (re-matches #"for \(var ([a-zA-Z0-9_]+): i32 = 0i; \1 < ([0-9]+)i; \1 \+= 1i\) \{" line)
          (let [[_ idx-var bound-str] (re-matches #"for \(var ([a-zA-Z0-9_]+): i32 = 0i; \1 < ([0-9]+)i; \1 \+= 1i\) \{" line)
                bound #?(:jolt (read-string bound-str)
                         :cljd (int/parse bound-str)
                         :clj (Long/parseLong bound-str)
                         :cljs (js/parseInt bound-str 10))
                end-idx (loop [j (inc i)]
                          (if (= "}" (str/trim (nth lines j)))
                            j
                            (recur (inc j))))
                body (subvec lines (inc i) end-idx)
                env' (reduce (fn [e k]
                               (run-scalar-lines body (assoc e idx-var k)))
                             env
                             (range bound))]
            (recur (inc end-idx) env'))

          (re-matches #"(?:let|var) ([a-zA-Z0-9_]+): f32 = (.+);" line)
          (let [[_ result expression] (re-matches #"(?:let|var) ([a-zA-Z0-9_]+): f32 = (.+);" line)]
            (recur (inc i) (assoc env result (eval-scalar-expr env expression))))

          (re-matches #"([a-zA-Z0-9_]+) = (.+);" line)
          (let [[_ result expression] (re-matches #"([a-zA-Z0-9_]+) = (.+);" line)]
            (recur (inc i) (assoc env result (eval-scalar-expr env expression))))

          (re-matches #"return ([a-zA-Z0-9_]+);" line)
          (let [[_ id] (re-matches #"return ([a-zA-Z0-9_]+);" line)]
            (env id))

          :else
          (recur (inc i) env))))))


(defn- run-scalar
  "Independent CPU oracle for the exact f32 subset in these fixtures.
   Interpret the emitted canonical `yang.wgsl` assignments and bounded loops,
   with exactly representable samples."
  [code values]
  (run-scalar-lines (vec (str/split-lines code)) values))


(deftest specialized-material
  (let [[graph options] (fixture heat)
        {:keys [freeze key program]} (gpu/specialize graph options)
        {digest :dao.nao.wgpu/digest wgsl :dao.nao.wgpu/wgsl} program
        canonical-sk (uast/specialization-key
                       graph
                       (assoc options
                              :binding-realization :legacy-material-v1
                              :output-transfer :linear
                              :alpha-mode :premultiplied))]
    (is (= (source/content-hash wgsl) freeze))
    (is (= (jing/blake3 wgsl) digest))
    (is (empty? (:dao.nao.wgpu/bindings program)))
    (is (command/valid? (assoc program :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [1 0])))
    (is (= 32 (count (:digest key))))
    (is (= (:digest canonical-sk) (wgpu-uast/bytes->hex (:digest key))))
    (is (= (:digest key) (wgpu-uast/hex->bytes (:digest canonical-sk))))
    (is (= (:address canonical-sk) (:address key)))
    (is (not= key (gpu/specialization-key graph (assoc options :features #{:f16}))))
    (is (= (str "@fragment fn material(@location(0) arg0: f32) -> @location(0) f32 {\n"
                "    let v0: f32 = arg0;\n"
                "    let v1: f32 = 0.5f;\n"
                "    let v2: f32 = mix(v0, v1, v1);\n"
                "    return v2;\n"
                "}\n") wgsl))
    (doseq [[input expected] [[0.0 0.25] [0.5 0.5] [1.0 0.75]]]
      (is (= expected (run-scalar wgsl {"arg0" input}))))
    (is (not (str/includes? wgsl "auto")))))


(defn refused
  [args]
  (try (apply gpu/specialize args) nil
       (catch #?(:jolt Exception :cljd Object :cljs :default :default Exception) e (:reason (ex-data e)))))


(deftest refused-material
  (doseq [[node expected-reason]
          [[{:type :effect} :unsupported-node]
           [{:type :invoke :name :missing} :call]
           [{:type :invoke :name :missing :args nil} :call]
           [{:type :call :op :dpdx :args [x]} :unsupported-primitive]
           [{:type :call :op :mix :args [x]} :unsupported-primitive]
           [{:type :call :op :min :args [x]} :unsupported-primitive]
           [{:type :call :op :mix :args nil} :unsupported-primitive]
           [{:type :call :op :min :args nil} :unsupported-primitive]
           [{:type :call :op :add :args nil} :operand-types]
           [{:type :read :field :bad :index x} :field-bounds]
           [{:type :fold :over :missing :count {:type :literal :value 1 :value-type :i32}
             :init x :body {:type :fold/acc}} :loop-bound]
           [{:type :call :op :add :args [x {:type :literal :value true :value-type :bool}]} :operand-types]]]
    (is (= expected-reason (refused (fixture node))) (pr-str node)))
  (is (= :interface (refused (assoc-in (fixture heat) [1 :layout] "auto"))))
  (is (= :specialization-pins (refused (assoc-in (fixture heat) [0 :graph :stage] :compute))))
  ;; P1-03: wgpu/specialize and wgpu/specialization-key are locked to :legacy-material-v1
  (let [[admitted options] (fixture heat)
        bypass-opts (assoc options :binding-realization :packed-uniform-v1
                           :entry :shader/main :layout [:bad])]
    (is (= :interface (refused [admitted bypass-opts])))
    (is (= :interface
           (try (gpu/specialization-key admitted bypass-opts) nil
                (catch #?(:jolt Exception :cljd Object :cljs :default :default Exception) e
                  (:reason (ex-data e))))))))


(deftest legacy-qualification-aliasing-and-closed-envelope-p0-01
  ;; P0-01: reproduce Codex counterexample in BOTH insertion orders of :out and :legacy/out
  (let [oob-read {:type :read :field :f :index {:type :literal :value-type :i32 :value 2}}
        mk-case (fn [bodies]
                  (let [g {:stage :fragment
                           :inputs [{:name :heat :type :f32 :uniform false}]
                           :constants [{:name :half :type :f32 :value 0.5}]
                           :outputs [{:name :out :type :f32}]
                           :fields [{:name :f :type :f32 :length 1}]
                           :textures []
                           :functions {}
                           :bodies bodies}
                        a (gpu/address g)]
                    [{:status :admitted :graph g
                      :key {:graph a :stage :fragment :uniformity {:out :varying}
                            :constants {:half {:type :f32 :value 0.5}}}}
                     {:entry :material :manifest :hash/generator :approved [a :hash/generator]
                      :attribute-signature [[:heat :f32 false]] :precision :f32
                      :features #{} :layout [:f]}]))]
    (is (some? (refused (mk-case {:out oob-read :legacy/out heat})))
        "order 1: :out before :legacy/out must be refused")
    (is (some? (refused (mk-case {:legacy/out heat :out oob-read})))
        "order 2: :legacy/out before :out must be refused"))

  ;; P0-01: colliding :functions (:weight vs :legacy/weight) and mismatched ref
  (let [g {:stage :fragment
           :inputs [{:name :heat :type :f32 :uniform false}]
           :constants [{:name :half :type :f32 :value 0.5}]
           :outputs [{:name :out :type :f32}]
           :fields []
           :textures []
           :functions {:weight {:params [:w] :body {:type :effect}}
                       :legacy/weight {:params [:w] :body {:type :param :name :w}}}
           :bodies {:out {:type :invoke :name :weight :args [x]}}}
        a (gpu/address g)
        admitted {:status :admitted :graph g
                  :key {:graph a :stage :fragment :uniformity {:out :varying}
                        :constants {:half {:type :f32 :value 0.5}}}}
        opts {:entry :material :manifest :hash/generator :approved [a :hash/generator]
              :attribute-signature [[:heat :f32 false]] :precision :f32 :features #{} :layout []}]
    (is (= :unsupported-node (refused [admitted opts]))
        "injective qualification keeps :weight distinct from :legacy/weight so :effect is caught"))

  ;; P0-01: unknown top-level key in legacy graph is refused
  (let [[admitted opts] (fixture heat)
        g-extra (assoc (:graph admitted) :extra-top-key 42)
        a (gpu/address g-extra)]
    (is (some? (refused [(-> admitted (assoc :graph g-extra) (assoc-in [:key :graph] a))
                         (assoc opts :approved [a :hash/generator])]))))

  ;; P1-05: legacy individual uniform scalar array (stride 4 != 16) is refused
  (let [g {:stage :fragment
           :inputs [{:name :arr :type [:array :f32 4] :uniform true}
                    {:name :heat :type :f32 :uniform false}]
           :constants []
           :outputs [{:name :out :type :f32}]
           :fields []
           :textures []
           :functions {}
           :bodies {:out x}}
        a (gpu/address g)
        admitted {:status :admitted :graph g
                  :key {:graph a :stage :fragment :uniformity {:out :varying} :constants {}}}
        opts {:entry :material :manifest :hash/generator :approved [a :hash/generator]
              :attribute-signature [[:arr [:array :f32 4] true] [:heat :f32 false]]
              :precision :f32 :features #{} :layout [:arr]}]
    (is (= :interface (refused [admitted opts])))))


(deftest bounded-fold
  (let [[admitted options] (fixture heat)
        graph (-> (:graph admitted)
                  (assoc :fields [{:name :weights :length 2 :type :f32}]
                         :functions {:weight {:params [:w] :body {:type :call :op :mul
                                                                  :args [{:type :param :name :w} half-value]}}})
                  (assoc-in [:bodies :out]
                            {:type :fold :over :weights :count {:type :literal :value 2 :value-type :i32}
                             :init x :body {:type :call :op :add
                                            :args [{:type :fold/acc} {:type :invoke :name :weight
                                                                      :args [{:type :fold/element}]}]}}))
        args (fn [g]
               (let [a (gpu/address g)]
                 [(-> admitted (assoc :graph g) (assoc-in [:key :graph] a))
                  (assoc options :layout [:weights] :approved [a :hash/generator])]))
        shader (apply gpu/specialize (args graph))
        code (get-in shader [:program :dao.nao.wgpu/wgsl])]
    (is (= [[[0 0] :read-only-storage #{:fragment} {}]]
           (get-in shader [:program :dao.nao.wgpu/bindings])))
    (is (= 0.625 (run-scalar code {"arg0" 0.25 "field0[0]" 0.5 "field0[1]" 0.25})))
    (is (str/includes? code "array<f32, 2>"))
    (is (str/includes? code "for (var "))
    (is (str/includes? code "< 2i;"))
    (is (str/includes? code "field0[u32("))
    (is (not (str/includes? code "< 3i;")))
    (is (= :loop-bound (refused (args (assoc-in graph [:bodies :out :count :value] 3)))))
    (is (= :call (refused (args (assoc-in graph [:functions :weight :body]
                                          {:type :invoke :name :weight :args [half-value]})))))))


(deftest normalized-addresses
  (is (= (gpu/address [0 1]) (gpu/address [-0.0 1.0])))
  (is (not= (gpu/address [0 1]) (gpu/address [0 0.28]))))
