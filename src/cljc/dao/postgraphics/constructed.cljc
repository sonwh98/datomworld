(ns dao.postgraphics.constructed
  "Checks representations at their producer boundary."
  (:require [dao.postgraphics.binary :as binary]
            [dao.postgraphics.validation :as validation]))

(def ^:private i32-fields
  (into {} (map (fn [[_ [op fields]]]
                  [op (mapv first (filter #(= :i32 (second %)) fields))])
                binary/command-layouts)))

(defn- observed [value]
  (str (pr-str value) " (type " #?(:cljd (.-runtimeType value) :default (type value)) ")"))

(defn checked-record
  "Validate all signed wire fields without changing the record."
  [producer record]
  (doseq [field (get i32-fields (:op record))]
    (let [value (get record field)]
      (when-not (and (integer? value) (<= -2147483648 value 2147483647))
        (validation/reject!
          (str "producer " producer " op " (:op record) " field " field
               " expected integer in [-2147483648, 2147483647], observed " (observed value))))))
  record)

(defn checked-row
  "Validate a completed Packed12F row before it is consumed."
  [producer op row-index row]
  (when-not (and (vector? row) (= 12 (count row)))
    (validation/reject!
      (str "producer " producer " op " op " row " row-index
           " expected vector of 12 finite numbers, observed " (observed row))))
  (doseq [i (range 12)]
    (let [value (nth row i)]
      (when-not (validation/finite-number? value)
        (validation/reject!
          (str "producer " producer " op " op " row " row-index " component " i
               " expected finite number, observed " (observed value))))))
  row)

(defn packed-components
  "Consume and check each row as it is flattened."
  [producer op rows]
  (mapcat identity (map-indexed #(checked-row producer op %1 %2) rows)))

(defn pixel-int
  "Check a pixel value before the caller's narrowing conversion."
  [producer field value]
  (when-not (and (validation/finite-number? value)
                 (<= -2147483648 value 2147483647))
    (validation/reject!
      (str "producer " producer " op :scissor field " field " expected pixel number in "
           "[-2147483648, 2147483647], observed " (observed value))))
  (int value))
