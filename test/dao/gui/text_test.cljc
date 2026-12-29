(ns dao.gui.text-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.gui.text :as text]))


(defn- key-down
  [code & modifiers]
  {:event/kind :keyboard :event/phase :down
   :key {:code code} :modifiers (set modifiers)})


(defn- commit
  [value]
  {:event/kind :text-commit :text value})


(defn- preedit
  [value]
  {:event/kind :ime-preedit :text value :selection {:start 0 :length 0}})


(defn- replay
  [state & events]
  (reduce (fn [state event] (:state (text/step state event {}))) state events))


(deftest coalesces-adjacent-edits
  (let [typed (apply replay (text/editor-state "") (map commit ["h" "e" "l" "l" "o"]))]
    (is (= "hello" (:value typed)))
    (is (= 1 (count (:undo-stack typed))))
    (is (= "" (:value (replay typed (key-down :z :ctrl))))))
  (doseq [[code caret remaining] [[:backspace 3 "a"] [:delete 0 "c"]]]
    (let [base (assoc (text/editor-state "a😀c") :selection [caret caret])
          deleted (replay base (key-down code) (key-down code))
          undone (replay deleted (key-down :z :ctrl))]
      (is (= remaining (:value deleted)))
      (is (= 1 (count (:undo-stack deleted))))
      (is (= (select-keys base [:value :selection])
             (select-keys undone [:value :selection])))))
  (let [typed (replay (text/editor-state "xy") (commit "a"))
        repositioned (assoc typed :selection [3 3])]
    (is (= 2 (count (:undo-stack (replay repositioned (commit "b"))))))))


(deftest editing-boundaries
  (let [typed (replay (text/editor-state "") (commit "a"))]
    (doseq [[message events value groups]
            [["clipboard origin" [(assoc (commit "p") :origin :paste) (commit "b")] "apb" 3]
             ["clipboard read round trip" [(key-down :v :ctrl) (commit "p") (commit "b")] "apb" 3]
             ["newline from keyboard" [(key-down :enter) (commit "b")] "a\nb" 3]
             ["newline from text stream" [(commit "\n") (commit "b")] "a\nb" 3]
             ["explicit caret movement" [(key-down :home) (commit "b")] "ba" 2]
             ["explicit movement at an edge" [(key-down :end) (commit "b")] "ab" 2]
             ["cut" [(key-down :a :ctrl) (key-down :x :ctrl) (commit "b")] "b" 3]
             ["replace selection" [(key-down :a :ctrl) (commit "r") (commit "b")] "rb" 3]
             ["IME commit" [(preedit "候") (commit "補") (commit "b")] "a補b" 3]
             ["IME commit without a preedit event" [(assoc (commit "補") :origin :ime) (commit "b")] "a補b" 3]
             ["focus loss" [{:event/kind :focus-lost} (commit "b")] "ab" 2]
             ["routed focus loss" [{:event/kind :keyboard :event/phase :cancel :reason :focus-lost}
                                    (commit "b")] "ab" 2]
             ["redo" [(key-down :z :ctrl) (key-down :y :ctrl) (commit "b")] "ab" 2]
             ["empty redo still breaks typing" [(key-down :y :ctrl) (commit "b")] "ab" 2]]]
      (testing message
        (let [edited (apply replay typed events)]
          (is (= value (:value edited)))
          (is (= groups (count (:undo-stack edited)))))))
    (let [edited (replay typed (key-down :enter) (commit "b") (key-down :z :ctrl) (commit "c"))]
      (is (= "a\nc" (:value edited)))
      (is (empty? (:redo-stack edited)))
      (is (= "a\n" (:value (replay edited (key-down :z :ctrl)))))))
  (doseq [[first-code second-code] [[:backspace :delete] [:delete :backspace]]]
    (let [base (assoc (text/editor-state "abcd") :selection [2 2])
          edited (replay base (key-down first-code) (key-down second-code))]
      (is (= "ad" (:value edited)))
      (is (= 2 (count (:undo-stack edited))))))
  (let [base (assoc (text/editor-state "a\nb") :selection [3 3])
        edited (replay base (key-down :backspace) (key-down :backspace) (key-down :backspace))]
    (is (= 3 (count (:undo-stack edited))))))


(deftest document-filter-runs-before-commit
  (let [base (-> (text/editor-state "12")
                 (replay (key-down :end) (commit "3") (key-down :enter)
                         (key-down :z :ctrl) (key-down :home) (key-down :arrow-right :shift)))
        opts {:document-filter {:kind :digits-only}}
        rejected (text/step base (commit "x") opts)
        accepted (text/step base (commit "9") opts)]
    (is (seq (:undo-stack base)))
    (is (seq (:redo-stack base)))
    (is (= {:state base :effects []} rejected))
    (is (= "923" (get-in accepted [:state :value])))
    (is (= 0 (:invalidated-from accepted)))
    (is (empty? (get-in accepted [:state :redo-stack]))))
  (let [base (assoc (text/editor-state "😀1") :selection [1 2])
        max-two {:document-filter {:kind :max-length :max 2}}
        allowed {:document-filter {:kind :allowed-chars :chars "😀0"}}]
    (is (= "😀😀" (get-in (text/step base (commit "😀") max-two) [:state :value])))
    (is (= base (:state (text/step base (commit "00") max-two))))
    (is (= "😀😀0" (get-in (text/step base (commit "😀0") allowed) [:state :value])))
    (is (= base (:state (text/step base (commit "x") allowed))))
    (is (= {:state base :effects []}
           (text/step base (key-down :x :ctrl) {:document-filter (constantly false)}))))
  (let [base (text/editor-state "")
        transform (fn [{:keys [value range text origin]}]
                    (when (= ["" [0 0] "x" :typing] [value range text origin]) "😀"))
        accepted (text/step base (commit "x") {:document-filter transform})]
    (is (= "😀" (get-in accepted [:state :value])))
    (is (= [1 1] (get-in accepted [:state :selection])))
    (is (= 0 (:invalidated-from accepted)))
    (is (not-any? fn? (vals (:state accepted))))))


(deftest navigation-filter-runs-before-selection
  (let [base (assoc (text/editor-state "a😀bcd") :selection [1 1])
        shape {:carets {1 [10 0 1 10], 2 [20 0 1 10], 3 [30 0 1 10], 4 [40 0 1 10]}}
        opts {:shape shape :navigation-filter {:kind :protected-range :range [2 4]}}
        pointer (fn [phase x]
                  {:event/kind :pointer :phase phase :pointer {:id 1}
                   :local-position {:x x :y 0}})
        down (:state (text/step base (pointer :down 10) opts))
        drag (:state (text/step down (pointer :move 30) opts))
        up (:state (text/step drag (pointer :up 40) opts))]
    (is (= base (:state (text/step base (key-down :arrow-right) opts))))
    (is (= base (:state (text/step base (key-down :arrow-right :shift) opts))))
    (is (= [1 1] (get-in (text/step base (pointer :down 20) opts) [:state :selection])))
    (is (= [1 1] (:selection drag)))
    (is (= [1 4] (:selection up)))
    (is (nil? (:selection-pointer up)))
    (is (= [1 4] (get-in (text/step base (key-down :arrow-right :shift)
                                   {:navigation-filter
                                    (fn [{:keys [selection proposed-selection]}]
                                      (when (= [[1 1] [1 2]] [selection proposed-selection])
                                        [1 4]))})
                         [:state :selection])))))


(deftest provisional-composition-and-invalidation
  (let [base (assoc (text/editor-state "😀a\n日") :selection [4 4])
        preview (text/step base (preedit "に") {})
        updated (text/step (:state preview) (preedit "にほ") {})
        committed (text/step (:state updated) (commit "日本") {})
        undone (text/step (:state committed) (key-down :z :ctrl) {})
        redone (text/step (:state undone) (key-down :y :ctrl) {})]
    (is (= "😀a\n日" (get-in updated [:state :value])))
    (is (= "😀a\n日にほ" (:value (text/display (:state updated)))))
    (is (empty? (get-in preview [:state :undo-stack])))
    (is (empty? (get-in updated [:state :undo-stack])))
    (is (= [4 5 4 4 4] (mapv :invalidated-from [preview updated committed undone redone])))
    (is (= 1 (count (get-in committed [:state :undo-stack]))))
    (is (= "😀a\n日日本" (get-in redone [:state :value])))
    (is (= base (:state (text/step (:state updated) {:event/kind :focus-lost} {}))))
    (is (= base (:state (text/step (:state updated)
                                   {:event/kind :ime-preedit :event/phase :cancel} {}))))
    (is (= {:state (:state updated) :effects []}
           (text/step (:state updated) (commit "日本") {:document-filter {:kind :digits-only}})))
    (doseq [transition [preview updated committed undone redone]]
      (let [frozen-prefix (take 3 (text/scalars (:value (text/display (:state transition)))))]
        (is (= ["😀" "a" "\n"] frozen-prefix))
        (is (> (:invalidated-from transition) 3)))))
  (let [base (text/editor-state "😀😀")
        appended (text/step (assoc base :selection [2 2]) (commit "😀") {})
        inserted (text/step base (commit "😀") {})
        undone (text/step (:state inserted) (key-down :z :ctrl) {})]
    (is (= [2 0 0] (mapv :invalidated-from [appended inserted undone]))))
  (let [base (assoc (text/editor-state "😀ab") :selection [0 3])
        replaced (text/step base (commit "😀ac") {})]
    (is (= 2 (:invalidated-from replaced))))
  (let [base (assoc (text/editor-state "a😀b") :selection [3 3])
        deleted (replay base (key-down :backspace) (key-down :backspace))
        undone (text/step deleted (key-down :z :ctrl) {})]
    (is (= 1 (:invalidated-from undone))))
  (let [base (assoc (text/editor-state "あ") :selection [0 1])
        committed (replay base (preedit "あ") (commit "あ"))]
    (is (= 1 (count (:undo-stack committed))))
    (is (= [0 1] (:selection (replay committed (key-down :z :ctrl)))))))
