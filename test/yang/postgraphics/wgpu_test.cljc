(ns yang.postgraphics.wgpu-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [yang.postgraphics.wgpu-terminal :as gpu]
            [yang.postgraphics.wgpu.shaders.source :as source]))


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


(defn- run-scalar
  "Independent CPU oracle for the exact f32 subset in these fixtures.
   Interpret the emitted assignments, with exactly representable samples."
  [code values]
  (reduce
    (fn [env line]
      (if-let [[_ result expression] (re-matches #"  let (v[0-9]+): f32 = (.+);" line)]
        (let [[_ x y z] (re-matches #"mix\((v[0-9]+), (v[0-9]+), (v[0-9]+)\)" expression)
              [_ a op b] (re-matches #"\((v[0-9]+) ([+*]) (v[0-9]+)\)" expression)]
          (assoc env result
                 (cond x (+ (* (env x) (- 1.0 (env z))) (* (env y) (env z)))
                       a ((if (= op "+") + *) (env a) (env b))
                       (= expression "5e-1f") 0.5
                       :else (env expression))))
        (if-let [[_ id] (re-matches #"  return (v[0-9]+);" line)] (reduced (env id)) env)))
    values (str/split-lines code)))


(deftest specialized-material
  (let [[graph options] (fixture heat)
        {:keys [freeze key program]} (gpu/specialize graph options)
        {digest :dao.nao.wgpu/digest wgsl :dao.nao.wgpu/wgsl} program]
    (is (= (source/content-hash wgsl) freeze))
    (is (= (jing/blake3 wgsl) digest))
    (is (empty? (:dao.nao.wgpu/bindings program)))
    (is (command/valid? (assoc program :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [1 0])))
    (is (= 32 (count (:digest key))))
    (is (not= key (gpu/specialization-key graph (assoc options :features #{:f16}))))
    (is (= (str "@fragment fn material(@location(0) arg0: f32) -> @location(0) f32 {\n"
                "  let v0: f32 = arg0;\n  let v1: f32 = 5e-1f;\n  let v2: f32 = 5e-1f;\n"
                "  let v3: f32 = mix(v0, v1, v2);\n  return v3;\n}\n") wgsl))
    (doseq [[input expected] [[0.0 0.25] [0.5 0.5] [1.0 0.75]]]
      (is (= expected (run-scalar wgsl {"arg0" input}))))
    (is (not (str/includes? wgsl "auto")))))


(defn refused
  [args]
  (try (apply gpu/specialize args) nil
       (catch #?(:cljd Object :cljs :default :default Exception) e (:reason (ex-data e)))))


(deftest refused-material
  (doseq [node [{:type :effect} {:type :invoke :name :missing}
                {:type :call :op :dpdx :args [x]} {:type :read :field :bad :index x}
                {:type :call :op :add :args [x {:type :literal :value true :value-type :bool}]}]]
    (is (some? (refused (fixture node)))))
  (is (= :interface (refused (assoc-in (fixture heat) [1 :layout] "auto"))))
  (is (= :specialization-pins (refused (assoc-in (fixture heat) [0 :graph :stage] :compute)))))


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
    (is (str/includes? code "field0[0]"))
    (is (str/includes? code "field0[1]"))
    (is (not (str/includes? code "field0[2]")))
    (is (= :loop-bound (refused (args (assoc-in graph [:bodies :out :count :value] 3)))))
    (is (= :call (refused (args (assoc-in graph [:functions :weight :body]
                                          {:type :invoke :name :weight :args [half-value]})))))))


(deftest normalized-addresses
  (is (= (gpu/address [0 1]) (gpu/address [-0.0 1.0])))
  (is (not= (gpu/address [0 1]) (gpu/address [0 0.28]))))
