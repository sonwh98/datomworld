(ns yang.wgsl
  "Pure, portable .cljc CHP-inspired EDN-to-WGSL compiler
   (docs/design/yang.postgraphics.wgsl.md Part I, §2–§4).

   Repository Layer 3 leaf compiler with strict acyclic dependencies:
   requires ONLY `clojure.string` and Layer 0 `dao.host.{bytes,float,hash,text}`
   identically across CLJ, CLJS, CLJD, and Jolt (zero host-only imports).

   Four pure passes:
   1. Context-sensitive Hiccup flattening (module decl lists and statement
      blocks only; never expression/argument/field/parameter lists, and never
      re-interpreting flattened body elements as `:fn` options).
   2. Reachable helper splicing from optional `:library` map in deterministic
      topological order (lexicographic name tie-break; cycle refusal).
   3. Static structural validation (closed v1 grammar, WGSL ASCII identifiers
      and reserved words, finite/bounded numeric literals, exact W3C WGSL
      decimal `:f32-lit` productions, declared struct type resolution,
      entry-point stage/builtin compatibility, duplicate names/bindings/
      locations/cases, runtime-sized array placement across both statements
      and constants, and memoized O(V+E) struct graph checks).
   4. Host-independent canonical formatting via `dao.host.float/float-digits`
      (identical shortest round-trip AbstractFloat across all 4 runtimes,
      pure IEEE-754 binary64->binary32 rounding for `[:f32 n]`, canonical
      parameterized types, 4-space indentation, tree-preserving minimal
      parenthesization with WGSL template-list discovery protection) +
      SHA-256 digest."
  (:require
    [clojure.string :as str]
    [dao.host.bytes :as bytes]
    [dao.host.float :as hfloat]
    [dao.host.hash :as hash]
    [dao.host.text :as text]))


;; =============================================================================
;; Content Hash
;; =============================================================================

(def ^:private hex-digits "0123456789abcdef")


(def ^:private hex-values
  (into {} (map (fn [i] [(subs hex-digits i (inc i)) i])) (range 16)))


(defn content-hash
  "Lowercase 64-hex SHA-256 of the emitted WGSL's exact UTF-8 bytes."
  [wgsl]
  (let [digest (bytes/to-vector (hash/sha256-bytes (text/utf8-encode wgsl)))]
    (apply str
           (map (fn [b]
                  (let [hi (quot b 16)
                        lo (rem b 16)]
                    (str (subs hex-digits hi (inc hi))
                         (subs hex-digits lo (inc lo)))))
                digest))))


;; =============================================================================
;; Four-Runtime Portable Numeric Primitives (Strictly Over dao.host.float)
;; (Always ordered :jolt -> :cljd -> :clj -> :cljs)
;; =============================================================================

(defn- to-double
  "Coerce a host number to binary64 across all four runtimes."
  [x]
  #?(:jolt (* 1.0 x)
     :cljd (double x)
     :clj (double x)
     :cljs x))


(defn- exact-int?
  "True when `x` is an exact integer (not a float/double/ratio or JS -0.0)."
  [x]
  #?(:jolt (integer? x)
     :cljd (dart/is? x int)
     :clj (integer? x)
     :cljs (and (number? x)
                (js/Number.isSafeInteger x)
                (not (and (zero? x) (neg? (/ 1.0 x)))))))


(defn- finite-number?
  "True when `x` is a finite real number (excluding NaN and +/-Infinity)."
  [x]
  (and (number? x) (hfloat/finite? (to-double x))))


(defn- neg-zero?
  "True when finite number `x` is IEEE-754 negative zero (-0.0)."
  [x]
  (= "8000000000000000" (hfloat/float64->bits (to-double x))))


(defn- parse-hex32
  "Parse 8 lowercase hex digits into an unsigned 32-bit native integer."
  [h]
  (reduce (fn [acc i]
            (+ (* 16 acc) (get hex-values (subs h i (inc i)))))
          0
          (range 8)))


(def ^:private pow2-int-table
  "Exact integer powers of two 2^0 .. 2^52 (all <= 2^52 < JS MAX_SAFE_INTEGER)."
  (vec (take 53 (iterate #(* 2 %) 1))))


(defn- f32-round
  "Pure IEEE-754 binary64 -> binary32 round-to-nearest-ties-to-even implemented
   strictly over `dao.host.float/{float64->bits,bits->float64,pow2,signed}`.
   Returns the exact binary64 value of the rounded binary32 (or +/-Inf / NaN
   when non-finite or overflowing binary32)."
  [x]
  (let [d (to-double x)
        bits-hex (hfloat/float64->bits d)
        hi (parse-hex32 (subs bits-hex 0 8))
        lo (parse-hex32 (subs bits-hex 8 16))
        sign (quot hi 0x80000000)
        is-neg? (= 1 sign)
        exp64 (rem (quot hi 0x100000) 0x800)
        frac-hi (rem hi 0x100000)
        frac64 (+ (* frac-hi 4294967296) lo)
        signed-zero (fn []
                      (hfloat/bits->float64
                        (if is-neg? "8000000000000000" "0000000000000000")))
        signed-inf (fn []
                     (hfloat/bits->float64
                       (if is-neg? "fff0000000000000" "7ff0000000000000")))]
    (cond
      (= exp64 2047) d
      (zero? exp64) (signed-zero)
      :else
      (let [e (- exp64 1023)]
        (cond
          (> e 127) (signed-inf)
          (< e -150) (signed-zero)

          ;; Normal binary32 range: -126 <= e <= 127
          (>= e -126)
          (let [q (quot frac64 536870912)
                rem29 (rem frac64 536870912)
                round-up? (or (> rem29 268435456)
                              (and (= rem29 268435456) (odd? q)))
                q' (if round-up? (inc q) q)]
            (if (= q' 8388608)
              (let [e' (inc e)]
                (if (> e' 127)
                  (signed-inf)
                  (hfloat/signed is-neg? (hfloat/pow2 e'))))
              (hfloat/signed is-neg? (* (+ 8388608 q') (hfloat/pow2 (- e 23))))))

          ;; Half of binary32 min subnormal: e = -150
          (= e -150)
          (if (pos? frac64)
            (hfloat/signed is-neg? (hfloat/pow2 -149))
            (signed-zero))

          ;; Subnormal binary32 range: -149 <= e <= -127
          :else
          (let [shift (- -97 e)
                denom (nth pow2-int-table shift)
                half (nth pow2-int-table (dec shift))
                sig64 (+ 4503599627370496 frac64)
                q (quot sig64 denom)
                r (rem sig64 denom)
                round-up? (or (> r half) (and (= r half) (odd? q)))
                q' (if round-up? (inc q) q)]
            (if (zero? q')
              (signed-zero)
              (hfloat/signed is-neg? (* q' (hfloat/pow2 -149))))))))))


(defn- repeat-zeros
  [n]
  (apply str (repeat n "0")))


(defn- format-double
  "Host-independent canonical AbstractFloat formatting strictly via
   `dao.host.float/float-digits`:
   - identical shortest round-trip decimal digits across CLJ, CLJS, CLJD, Jolt,
   - preserves `-0.0` vs `0.0`,
   - forces `.0` when no fractional part or exponent is present,
   - lowercase `e`, no `+`, no leading-zero exponent padding,
   - scientific notation strictly when `0 < |x| < 1e-4` or `|x| >= 1e7`,
     positional otherwise."
  [x]
  (let [d (to-double x)]
    (if (zero? d)
      (if (neg-zero? d) "-0.0" "0.0")
      (let [is-neg? (neg? d)
            sign (if is-neg? "-" "")
            [sig exp10] (hfloat/float-digits d)]
        (if (or (< exp10 -4) (>= exp10 7))
          (if (= 1 (count sig))
            (str sign sig "e" exp10)
            (str sign (subs sig 0 1) "." (subs sig 1) "e" exp10))
          (if (neg? exp10)
            (str sign "0." (repeat-zeros (- -1 exp10)) sig)
            (let [int-len (inc exp10)
                  n (count sig)]
              (if (<= n int-len)
                (str sign sig (repeat-zeros (- int-len n)) ".0")
                (str sign (subs sig 0 int-len) "." (subs sig int-len))))))))))


;; =============================================================================
;; WGSL Identifiers, Reserved Words & Literal Syntax Checks
;; =============================================================================

;; W3C WGSL Specification §15.3 (Keywords) & §15.4 (Reserved Words)
(def ^:private wgsl-reserved-words
  #{"alias" "break" "case" "const" "const_assert" "continue" "continuing"
    "default" "diagnostic" "discard" "else" "enable" "false" "fn" "for"
    "if" "let" "loop" "override" "requires" "return" "struct" "switch"
    "true" "var" "while"
    ;; Reserved words
    "NULL" "Self" "abstract" "active" "alignas" "alignof" "as" "asm"
    "asm_fragment" "async" "attribute" "auto" "await" "become" "cast"
    "catch" "class" "co_await" "co_return" "co_yield" "coherent"
    "column_major" "common" "compile" "compile_fragment" "concept"
    "const_cast" "consteval" "constexpr" "constinit" "crate" "debugger"
    "decltype" "delete" "demote" "demote_to_helper" "do" "dynamic_cast"
    "enum" "explicit" "export" "extends" "extern" "external" "fallthrough"
    "filter" "final" "finally" "friend" "from" "fxgroup" "get" "goto"
    "groupshared" "highp" "impl" "implements" "import" "inline"
    "instanceof" "interface" "layout" "lowp" "macro" "macro_rules" "match"
    "mediump" "meta" "mod" "module" "move" "mut" "mutable" "namespace"
    "new" "nil" "noexcept" "noinline" "nointerpolation" "non_coherent"
    "noncoherent" "noperspective" "null" "nullptr" "of" "operator"
    "package" "packoffset" "partition" "pass" "patch" "pixelfragment"
    "precise" "precision" "premerge" "priv" "protected" "pub" "public"
    "readonly" "ref" "regardless" "register" "reinterpret_cast" "require"
    "resource" "restrict" "self" "set" "shared" "sizeof" "smooth" "snorm"
    "static" "static_assert" "static_cast" "std" "subroutine" "super"
    "target" "template" "this" "thread_local" "throw" "trait" "try" "type"
    "typedef" "typeid" "typename" "typeof" "union" "unless" "unorm"
    "unsafe" "unsized" "use" "using" "varying" "virtual" "volatile" "wgsl"
    "where" "with" "writeonly" "yield"})


;; Explicitly deferred v2+ call targets (§2.5)
(def ^:private deferred-call-targets
  #{:workgroupBarrier :storageBarrier :textureBarrier :workgroupUniformLoad
    :bitcast
    :atomicLoad :atomicStore :atomicAdd :atomicSub :atomicMax :atomicMin
    :atomicAnd :atomicOr :atomicXor :atomicExchange :atomicCompareExchangeWeak})


;; Explicitly deferred v2+ types (atomics, f16 half-precision)
(def ^:private deferred-type-kws
  #{:atomic :f16 :vec2h :vec3h :vec4h :mat2x2h :mat3x3h :mat4x4h})


;; Explicitly deferred v2+ attributes & builtins (§2.5 -> :yang.wgsl/unknown-form)
(def ^:private deferred-attr-keys
  #{:align :size :interpolate :invariant})


(def ^:private deferred-builtins
  #{:frag_depth})


(defn- ascii-alpha?
  [c]
  (or (<= 65 c 90) (<= 97 c 122)))


(defn- ascii-digit?
  [c]
  (<= 48 c 57))


(defn- ascii-ident-rest?
  [c]
  (or (ascii-alpha? c) (ascii-digit? c) (= 95 c)))


(defn- valid-ident-str?
  "W3C WGSL §15.1 ASCII ident_pattern_token:
   `([A-Za-z][A-Za-z0-9_]*|_[A-Za-z0-9][A-Za-z0-9_]*)`, excluding keywords and
   reserved words."
  [s]
  (let [n (text/unit-count s)]
    (and (pos? n)
         (not (contains? wgsl-reserved-words s))
         (let [c0 (text/code-unit s 0)]
           (cond
             (ascii-alpha? c0)
             (loop [i 1]
               (or (= i n)
                   (and (ascii-ident-rest? (text/code-unit s i))
                        (recur (inc i)))))

             (= 95 c0)
             (and (>= n 2)
                  (let [c1 (text/code-unit s 1)]
                    (or (ascii-alpha? c1) (ascii-digit? c1)))
                  (loop [i 2]
                    (or (= i n)
                        (and (ascii-ident-rest? (text/code-unit s i))
                             (recur (inc i))))))

             :else false)))))


(defn- valid-ident-kw?
  "True when `k` is an unqualified keyword whose name is a valid WGSL
   identifier and not a reserved word."
  [k]
  (and (keyword? k)
       (nil? (namespace k))
       (valid-ident-str? (name k))))


(defn- parse-bounded-exp
  "Parse an exponent digit slice [start, end) with sign `exp-neg?`, capping
   magnitude at `cap` (derived from mantissa length + overflow/underflow margin)
   so long mantissas can never cancel the cap."
  [s start end exp-neg? cap]
  (let [mag (loop [i start
                   acc 0]
              (if (< i end)
                (let [d (- (text/code-unit s i) 48)
                      acc' (min cap (+ (* acc 10) d))]
                  (recur (inc i) acc'))
                acc))]
    (if exp-neg? (- mag) mag)))


(defn- valid-f32-lit-str?
  "True when `s` matches the exact W3C WGSL §6.1.2 decimal_float_literal
   productions (with optional leading `-`, no `h` half suffix, rejecting
   leading zeros on suffix-only forms like `01f`/`00f`/`-01f`, and verifying
   finiteness via `dao.host.float/decimal->float` and `f32-round` while
   preserving the effective decimal exponent relative to significant digits)."
  [s]
  (when (string? s)
    (let [n (text/unit-count s)]
      (when (pos? n)
        (let [i0 (if (= 45 (text/code-unit s 0)) 1 0)
              i1 (loop [i i0]
                   (if (and (< i n) (ascii-digit? (text/code-unit s i)))
                     (recur (inc i))
                     i))
              int-digits (- i1 i0)
              has-dot? (and (< i1 n) (= 46 (text/code-unit s i1)))
              i2 (if has-dot?
                   (loop [i (inc i1)]
                     (if (and (< i n) (ascii-digit? (text/code-unit s i)))
                       (recur (inc i))
                       i))
                   i1)
              frac-digits (if has-dot? (- i2 (inc i1)) 0)
              mantissa-digits (+ int-digits frac-digits)
              exp-cap (+ mantissa-digits 1024)
              has-exp? (and (< i2 n)
                            (let [c (text/code-unit s i2)]
                              (or (= 101 c) (= 69 c))))
              [i3 exp-ok? exp-val]
              (if has-exp?
                (let [s0 (inc i2)
                      c-sign (when (< s0 n) (text/code-unit s s0))
                      exp-neg? (= 45 c-sign)
                      s1 (if (or (= 43 c-sign) (= 45 c-sign)) (inc s0) s0)
                      s2 (loop [i s1]
                           (if (and (< i n) (ascii-digit? (text/code-unit s i)))
                             (recur (inc i))
                             i))]
                  [s2 (> s2 s1) (if (> s2 s1) (parse-bounded-exp s s1 s2 exp-neg? exp-cap) 0)])
                [i2 true 0])
              has-f? (and (< i3 n) (= 102 (text/code-unit s i3)))
              i4 (if has-f? (inc i3) i3)
              ;; W3C WGSL §6.1.2: suffix-only production is `0f | [1-9][0-9]*f`
              suffix-only? (and has-f? (not has-dot?) (not has-exp?))
              suffix-only-ok? (or (not suffix-only?)
                                  (= int-digits 1)
                                  (not= 48 (text/code-unit s i0)))]
          (and (= i4 n)
               exp-ok?
               suffix-only-ok?
               (pos? mantissa-digits)
               (or has-dot? has-exp? has-f?)
               (let [digit-vals (into (mapv #(- (text/code-unit s %) 48) (range i0 i1))
                                      (when has-dot?
                                        (mapv #(- (text/code-unit s %) 48) (range (inc i1) i2))))
                     first-nz (loop [i 0]
                                (cond
                                  (= i mantissa-digits) nil
                                  (pos? (nth digit-vals i)) i
                                  :else (recur (inc i))))]
                 (if (nil? first-nz)
                   ;; All mantissa digits are zero -> exact 0.0 (always finite)
                   true
                   (let [last-nz (loop [i (dec mantissa-digits)]
                                   (if (pos? (nth digit-vals i))
                                     i
                                     (recur (dec i))))
                         sig (subvec digit-vals first-nz (inc last-nz))
                         eff-exp (+ exp-val (- int-digits last-nz 1))
                         d (hfloat/decimal->float sig eff-exp)]
                     (and (hfloat/finite? d)
                          (or (not has-f?)
                              (hfloat/finite? (f32-round d)))))))))))))


;; =============================================================================
;; Grammar Tables (Closed v1)
;; =============================================================================

(def ^:private i32-min -2147483648)
(def ^:private i32-max 2147483647)
(def ^:private u32-max 4294967295)


(def ^:private v1-builtins
  #{:position :vertex_index :instance_index :global_invocation_id})


;; Stage/direction compatibility table for closed v1 builtins (W3C WGSL §12.3.1)
(def ^:private stage-input-builtins
  {:vertex #{:vertex_index :instance_index}
   :fragment #{:position}
   :compute #{:global_invocation_id}})


(def ^:private stage-output-builtins
  {:vertex #{:position}
   :fragment #{}
   :compute #{}})


(def ^:private v1-stages
  #{:vertex :fragment :compute})


(def ^:private v1-scalar-types
  {:f32 "f32"
   :i32 "i32"
   :u32 "u32"
   :bool "bool"})


(def ^:private v1-vec-shorthands
  {:vec2f [:vec2 :f32]
   :vec3f [:vec3 :f32]
   :vec4f [:vec4 :f32]
   :vec2u [:vec2 :u32]
   :vec3u [:vec3 :u32]
   :vec4u [:vec4 :u32]
   :vec2i [:vec2 :i32]
   :vec3i [:vec3 :i32]
   :vec4i [:vec4 :i32]})


(def ^:private v1-mat-shorthands
  {:mat2x2f [:mat2x2 :f32]
   :mat3x3f [:mat3x3 :f32]
   :mat4x4f [:mat4x4 :f32]})


(def ^:private v1-vec-tags
  {:vec2 2 :vec3 3 :vec4 4})


(def ^:private v1-mat-tags
  {:mat2x2 "mat2x2" :mat3x3 "mat3x3" :mat4x4 "mat4x4"})


(def ^:private v1-componentless-vecs
  #{:vec2 :vec3 :vec4})


(def ^:private v1-storage-texel-formats
  #{:rgba8unorm :rgba8snorm :rgba8uint :rgba8sint
    :rgba16uint :rgba16sint :rgba16float
    :r32uint :r32sint :r32float
    :rg32uint :rg32sint :rg32float
    :rgba32uint :rgba32sint :rgba32float
    :bgra8unorm})


(def ^:private v1-storage-texture-access
  {:read "read"
   :write "write"
   :read-write "read_write"})


(def ^:private v1-storage-var-access
  {:read "read"
   :read-write "read_write"})


(def ^:private v1-attr-keys
  #{:location :builtin})


(def ^:private v1-var-opt-keys
  #{:group :binding :space :access})


(def ^:private v1-fn-opt-keys
  #{:stage :workgroup-size})


(def ^:private v1-decl-tags
  #{:const :struct :var :fn})


(def ^:private v1-compound-assign-ops
  {:+= "+="
   :-= "-="
   :*= "*="
   (keyword "/=") "/="
   :div= "/="})


(def ^:private v1-inc-dec-ops
  {:++ "++"
   :-- "--"})


(def ^:private v1-binary-ops
  {:+ "+"
   :- "-"
   :* "*"
   :/ "/"
   :% "%"
   :bit-and "&"
   :bit-or "|"
   :bit-xor "^"
   :shl "<<"
   :shr ">>"
   :== "=="
   :!= "!="
   :< "<"
   :<= "<="
   :> ">"
   :>= ">="
   :&& "&&"
   :|| "||"})


(def ^:private v1-nary-ops
  #{:+ :* :&& :||})


(def ^:private v1-unary-ops
  {:neg "-"
   :! "!"
   :bit-not "~"
   :& "&"})


(def ^:private template-angle-ops
  #{:< :<= :> :>= :shl :shr})


;; W3C WGSL §17 @must_use builtin functions (forbidden as bare expression statements)
(def ^:private wgsl-must-use-builtins
  #{;; Logical
    :all :any :select
    ;; Array
    :arrayLength
    ;; Numeric / Math
    :abs :acos :acosh :asin :asinh :atan :atan2 :atanh :ceil :clamp :cos :cosh
    :countLeadingZeros :countOneBits :countTrailingZeros :cross :degrees
    :determinant :distance :dot :dot4U8Packed :dot4I8Packed :exp :exp2
    :extractBits :faceForward :firstLeadingBit :firstTrailingBit :floor :fma
    :fract :frexp :insertBits :inverseSqrt :ldexp :length :log :log2 :max :min
    :mix :modf :normalize :pow :quantizeToF16 :radians :reflect :refract
    :reverseBits :round :saturate :sign :sin :sinh :smoothstep :sqrt :step :tan
    :tanh :transpose :trunc
    ;; Derivatives
    :dpdx :dpdxCoarse :dpdxFine :dpdy :dpdyCoarse :dpdyFine
    :fwidth :fwidthCoarse :fwidthFine
    ;; Texture read / query (textureStore is void and permitted in :expr)
    :textureDimensions :textureGather :textureGatherCompare :textureLoad
    :textureNumLayers :textureNumLevels :textureNumSamples :textureSample
    :textureSampleBias :textureSampleCompare :textureSampleCompareLevel
    :textureSampleGrad :textureSampleLevel :textureSampleBaseClampToEdge
    ;; Packing / unpacking
    :pack4x8snorm :pack4x8unorm :pack4xI8 :pack4xU8 :pack4xI8Clamp :pack4xU8Clamp
    :pack2x16snorm :pack2x16unorm :pack2x16float
    :unpack4x8snorm :unpack4x8unorm :unpack4xI8 :unpack4xU8
    :unpack2x16snorm :unpack2x16unorm :unpack2x16float})


(def ^:private v1-inferred-constructors
  "W3C WGSL inferred constructor names (value-producing `@must_use` calls unless
   shadowed by a module- or library-defined `:fn`)."
  #{:vec2 :vec3 :vec4
    :mat2x2 :mat2x3 :mat2x4
    :mat3x2 :mat3x3 :mat3x4
    :mat4x2 :mat4x3 :mat4x4
    :array})


(defn- must-use-predeclared-target?
  "True when keyword `target` names a predeclared WGSL constructor or known
   `@must_use` builtin (forbidden as a bare `:expr` statement unless shadowed
   by a module- or library-defined `:fn`)."
  [target]
  (and (keyword? target)
       (or (contains? v1-inferred-constructors target)
           (contains? v1-scalar-types target)
           (contains? v1-vec-shorthands target)
           (contains? v1-mat-shorthands target)
           (contains? wgsl-must-use-builtins target))))


;; =============================================================================
;; Diagnostics Helper
;; =============================================================================

(defn- diag
  [code path message]
  {:code code :path path :message message})


(defn- error-result
  [diags]
  {:status :error
   :wgsl nil
   :content-hash nil
   :bindings []
   :entry-points []
   :diagnostics (vec diags)})


;; =============================================================================
;; Pass 1: Context-Sensitive Hiccup Flattening
;; =============================================================================

(def ^:private max-flatten-depth 256)


(defn- flatten-items
  "Flatten nested seqs, nil, and non-keyword-headed vectors strictly in
   declaration-list or statement-list positions. Keyword-headed vectors
   (actual AST forms) and non-collection atoms are kept intact for validation."
  ([items] (flatten-items items 0))
  ([items depth]
   (if (> depth max-flatten-depth)
     (vec items)
     (reduce
       (fn [acc item]
         (cond
           (nil? item) acc
           (seq? item) (into acc (flatten-items item (inc depth)))
           (and (vector? item)
                (or (empty? item) (not (keyword? (first item)))))
           (into acc (flatten-items item (inc depth)))
           :else (conj acc item)))
       []
       items))))


(defn- block-seq?
  "True when `x` is a valid statement-block container (a seq, or a vector
   that is empty or does not start with a keyword form tag)."
  [x]
  (or (seq? x)
      (and (vector? x)
           (or (empty? x) (not (keyword? (first x)))))))


(defn- parse-raw-fn-parts
  "Split an UNNORMALIZED `:fn` declaration vector into `{:fn-name :params :ret
   :opts :raw-body}` after checking `(>= (count form) 5)` before `nth`,
   distinguishing `opts` strictly by `(map? (nth form 4))` on the original
   unflattened form (preventing body maps from being promoted after nil
   flattening)."
  [form]
  (let [cnt (count form)
        has-opts? (and (>= cnt 5) (map? (nth form 4)))]
    {:fn-name (nth form 1)
     :params (nth form 2)
     :ret (nth form 3)
     :opts (when has-opts? (nth form 4))
     :raw-body (subvec form (if has-opts? 5 4))}))


(defn- parse-norm-fn-parts
  "Read a NORMALIZED `:fn` declaration produced by `normalize-decl`, where
   slot 4 is ALWAYS the explicit original `opts` (map or `nil`) and slot 5+
   are the normalized body statements."
  [decl]
  {:fn-name (nth decl 1)
   :params (nth decl 2)
   :ret (nth decl 3)
   :opts (nth decl 4)
   :body (subvec decl 5)})


(declare normalize-stmt normalize-stmts)


(defn- normalize-if
  [form]
  (let [cnt (count form)]
    (if (or (< cnt 3) (> cnt 4))
      form
      (let [test-expr (nth form 1)
            then-raw (nth form 2)
            then-norm (if (block-seq? then-raw)
                        (normalize-stmts then-raw)
                        then-raw)]
        (if (= cnt 3)
          [:if test-expr then-norm]
          (let [else-raw (nth form 3)
                else-norm (cond
                            (nil? else-raw) nil
                            (and (vector? else-raw) (= :if (first else-raw)))
                            (normalize-if else-raw)
                            (block-seq? else-raw)
                            (normalize-stmts else-raw)
                            :else else-raw)]
            [:if test-expr then-norm else-norm]))))))


(defn- normalize-switch-clause
  [clause]
  (if (and (vector? clause) (>= (count clause) 1))
    (into [(first clause)] (normalize-stmts (subvec clause 1)))
    clause))


(defn- normalize-stmt
  [stmt]
  (if-not (and (vector? stmt) (keyword? (first stmt)))
    stmt
    (case (first stmt)
      :if (normalize-if stmt)
      :for (if (>= (count stmt) 4)
             (into (subvec stmt 0 4) (normalize-stmts (subvec stmt 4)))
             stmt)
      :while (if (>= (count stmt) 2)
               (into (subvec stmt 0 2) (normalize-stmts (subvec stmt 2)))
               stmt)
      :switch (if (>= (count stmt) 2)
                (into (subvec stmt 0 2) (map normalize-switch-clause (subvec stmt 2)))
                stmt)
      stmt)))


(defn- normalize-stmts
  [raw-stmts]
  (mapv normalize-stmt (flatten-items raw-stmts)))


(defn- normalize-decl
  "Normalize a top-level declaration. For `:fn`, preserves the original-position
   `opts` (map or `nil`) explicitly at slot 4 so flattened body maps can never
   be reinterpreted as function options."
  [decl]
  (if (and (vector? decl) (= :fn (first decl)) (>= (count decl) 4))
    (let [{:keys [fn-name params ret opts raw-body]} (parse-raw-fn-parts decl)
          body (normalize-stmts raw-body)]
      (into [:fn fn-name params ret opts] body))
    decl))


;; =============================================================================
;; Type Classification Helpers
;; =============================================================================

(defn- handle-type?
  "True when `t` is a WGSL handle type (texture or sampler)."
  [t]
  (or (= t :sampler)
      (= t :texture-depth-2d)
      (and (vector? t)
           (contains? #{:texture-2d :texture-storage-2d} (first t)))))


(defn- builtin-non-struct-type-kw?
  [k]
  (or (contains? v1-scalar-types k)
      (contains? v1-vec-shorthands k)
      (contains? v1-mat-shorthands k)
      (contains? v1-componentless-vecs k)
      (contains? deferred-type-kws k)
      (= k :void)
      (= k :sampler)
      (= k :texture-depth-2d)))


(defn- return-with-attr?
  "Distinguish `[type attr-map]` return specification from a parameterized
   type vector such as `[:vec3 :f32]`."
  [ret]
  (and (vector? ret) (= 2 (count ret)) (map? (second ret))))


(defn- void-return?
  [ret]
  (or (nil? ret) (= ret :void)))


(defn- decl-name
  "Return the declared top-level name of a well-shaped declaration, or nil."
  [decl]
  (when (and (vector? decl) (keyword? (first decl)))
    (case (first decl)
      (:const :struct :fn) (when (>= (count decl) 2) (nth decl 1))
      :var (when (>= (count decl) 3) (nth decl 2))
      nil)))


;; =============================================================================
;; Pass 2: Static Reference Extraction & Reachable Library Splicing
;; =============================================================================

(defn- collect-type-refs
  [t refs]
  (cond
    (keyword? t)
    (if (builtin-non-struct-type-kw? t)
      refs
      (conj refs t))

    (vector? t)
    (if (return-with-attr? t)
      (collect-type-refs (first t) refs)
      (case (first t)
        :array (if (>= (count t) 2)
                 (collect-type-refs (nth t 1) refs)
                 refs)
        refs))

    :else refs))


(defn- collect-expr-refs
  [expr locals refs]
  (cond
    (keyword? expr)
    (if (contains? locals expr) refs (conj refs expr))

    (vector? expr)
    (if (empty? expr)
      refs
      (case (first expr)
        (:i32 :u32 :f32 :f32-lit) refs
        :. (if (>= (count expr) 2)
             (collect-expr-refs (nth expr 1) locals refs)
             refs)
        :nth (reduce (fn [r e] (collect-expr-refs e locals r)) refs (subvec expr 1))
        :call (if (>= (count expr) 2)
                (let [target (nth expr 1)
                      r1 (cond
                           (keyword? target)
                           (if (contains? locals target)
                             refs
                             (conj refs target))
                           (vector? target)
                           (collect-type-refs target refs)
                           :else refs)]
                  (reduce (fn [r a] (collect-expr-refs a locals r)) r1 (subvec expr 2)))
                refs)
        (reduce (fn [r a] (collect-expr-refs a locals r)) refs (subvec expr 1))))

    :else refs))


(declare collect-stmts-refs)


(defn- collect-stmt-refs
  "Returns `[refs' locals']` after walking one normalized statement."
  [stmt locals refs]
  (if-not (and (vector? stmt) (keyword? (first stmt)))
    [refs locals]
    (let [tag (first stmt)]
      (if (or (= tag :set!) (contains? v1-compound-assign-ops tag))
        (if (= 3 (count stmt))
          [(-> refs
               (#(collect-expr-refs (nth stmt 1) locals %))
               (#(collect-expr-refs (nth stmt 2) locals %)))
           locals]
          [refs locals])
        (case tag
          (:let :var)
          (let [cnt (count stmt)]
            (cond
              (= cnt 3)
              [(collect-expr-refs (nth stmt 2) locals refs)
               (if (keyword? (nth stmt 1)) (conj locals (nth stmt 1)) locals)]
              (= cnt 4)
              [(-> refs
                   (#(collect-type-refs (nth stmt 2) %))
                   (#(collect-expr-refs (nth stmt 3) locals %)))
               (if (keyword? (nth stmt 1)) (conj locals (nth stmt 1)) locals)]
              :else [refs locals]))

          :var-decl
          (if (= 3 (count stmt))
            [(collect-type-refs (nth stmt 2) refs)
             (if (keyword? (nth stmt 1)) (conj locals (nth stmt 1)) locals)]
            [refs locals])

          (:++ :-- :expr)
          (if (= 2 (count stmt))
            [(collect-expr-refs (nth stmt 1) locals refs) locals]
            [refs locals])

          :return
          (if (= 2 (count stmt))
            [(collect-expr-refs (nth stmt 1) locals refs) locals]
            [refs locals])

          (:break :continue :discard)
          [refs locals]

          :if
          (let [cnt (count stmt)]
            (if (< cnt 3)
              [refs locals]
              (let [r1 (collect-expr-refs (nth stmt 1) locals refs)
                    r2 (if (vector? (nth stmt 2))
                         (collect-stmts-refs (nth stmt 2) locals r1)
                         r1)
                    r3 (if (= cnt 4)
                         (let [el (nth stmt 3)]
                           (cond
                             (nil? el) r2
                             (and (vector? el) (= :if (first el)))
                             (first (collect-stmt-refs el locals r2))
                             (vector? el)
                             (collect-stmts-refs el locals r2)
                             :else r2))
                         r2)]
                [r3 locals])))

          :for
          (if (< (count stmt) 4)
            [refs locals]
            (let [init-s (nth stmt 1)
                  cond-e (nth stmt 2)
                  step-s (nth stmt 3)
                  body (subvec stmt 4)
                  [r1 loc1] (if (some? init-s)
                              (collect-stmt-refs init-s locals refs)
                              [refs locals])
                  r2 (if (some? cond-e)
                       (collect-expr-refs cond-e loc1 r1)
                       r1)
                  [r3 _] (if (some? step-s)
                           (collect-stmt-refs step-s loc1 r2)
                           [r2 loc1])
                  r4 (collect-stmts-refs body loc1 r3)]
              [r4 locals]))

          :while
          (if (< (count stmt) 2)
            [refs locals]
            (let [r1 (collect-expr-refs (nth stmt 1) locals refs)
                  r2 (collect-stmts-refs (subvec stmt 2) locals r1)]
              [r2 locals]))

          :switch
          (if (< (count stmt) 2)
            [refs locals]
            (let [r1 (collect-expr-refs (nth stmt 1) locals refs)
                  r2 (reduce
                       (fn [r clause]
                         (if (and (vector? clause) (>= (count clause) 1))
                           (let [sel (first clause)
                                 r-sel (cond
                                         (= sel :default) r
                                         (keyword? sel)
                                         (if (contains? locals sel) r (conj r sel))
                                         (and (vector? sel) (not (#{:i32 :u32} (first sel))))
                                         (reduce (fn [rs s]
                                                   (if (and (keyword? s)
                                                            (not= s :default)
                                                            (not (contains? locals s)))
                                                     (conj rs s)
                                                     rs))
                                                 r
                                                 sel)
                                         :else r)]
                             (collect-stmts-refs (subvec clause 1) locals r-sel))
                           r))
                       r1
                       (subvec stmt 2))]
              [r2 locals]))

          [refs locals])))))


(defn- collect-stmts-refs
  [stmts locals refs]
  (first
    (reduce (fn [[r loc] st]
              (collect-stmt-refs st loc r))
            [refs locals]
            stmts)))


(defn- collect-decl-refs
  [decl]
  (if-not (and (vector? decl) (keyword? (first decl)))
    #{}
    (case (first decl)
      :const
      (case (count decl)
        3 (collect-expr-refs (nth decl 2) #{} #{})
        4 (-> #{}
              (#(collect-type-refs (nth decl 2) %))
              (#(collect-expr-refs (nth decl 3) #{} %)))
        #{})

      :struct
      (if (and (= 3 (count decl)) (vector? (nth decl 2)))
        (reduce (fn [r field]
                  (if (and (vector? field) (>= (count field) 2))
                    (collect-type-refs (nth field 1) r)
                    r))
                #{}
                (nth decl 2))
        #{})

      :var
      (if (= 4 (count decl))
        (collect-type-refs (nth decl 3) #{})
        #{})

      :fn
      (if (>= (count decl) 5)
        (let [{:keys [params ret body]} (parse-norm-fn-parts decl)
              r-params (if (vector? params)
                         (reduce (fn [r p]
                                   (if (and (vector? p) (>= (count p) 2))
                                     (collect-type-refs (nth p 1) r)
                                     r))
                                 #{}
                                 params)
                         #{})
              param-names (if (vector? params)
                            (into #{} (keep #(when (and (vector? %) (keyword? (first %)))
                                               (first %)))
                                  params)
                            #{})
              r-ret (if (void-return? ret)
                      r-params
                      (collect-type-refs ret r-params))]
          (collect-stmts-refs body param-names r-ret))
        #{})

      #{})))


(defn- validate-and-splice-library
  "Validate `:library` option and splice only transitively reachable library
   declarations once each in deterministic topological order (tie-broken by
   lexicographic `name`). Returns `{:decls [...] :diagnostics [...]}`."
  [module-decls opts]
  (cond
    (nil? opts)
    {:decls module-decls :diagnostics []}

    (not (map? opts))
    {:decls module-decls
     :diagnostics [(diag :yang.wgsl/invalid-options [:opts]
                         "emit options must be a map or nil")]}

    (not (every? #{:library} (keys opts)))
    {:decls module-decls
     :diagnostics [(diag :yang.wgsl/invalid-options [:opts]
                         (str "Unknown emit option keys: "
                              (str/join ", " (sort (map str (remove #{:library} (keys opts)))))))]}

    (nil? (:library opts))
    {:decls module-decls :diagnostics []}

    (not (map? (:library opts)))
    {:decls module-decls
     :diagnostics [(diag :yang.wgsl/invalid-options [:opts :library]
                         ":library option must be a map of {kw decl-edn}")]}

    :else
    (let [lib (:library opts)
          lib-key-diags
          (reduce (fn [ds k]
                    (if (valid-ident-kw? k)
                      ds
                      (conj ds (diag :yang.wgsl/invalid-options [:opts :library k]
                                     (str "Library key must be a valid WGSL identifier keyword: "
                                          (pr-str k))))))
                  []
                  (sort-by str (keys lib)))]
      (if (seq lib-key-diags)
        {:decls module-decls :diagnostics lib-key-diags}
        (let [module-names (into #{} (keep decl-name) module-decls)
              seed-refs (into #{}
                              (comp (mapcat collect-decl-refs)
                                    (filter #(and (contains? lib %)
                                                  (not (contains? module-names %)))))
                              module-decls)
              ;; BFS over library to discover all transitively reachable entries
              [norm-lib reachable mismatch-diags]
              (loop [queue (vec (sort-by name seed-refs))
                     seen #{}
                     norm {}
                     diags []]
                (if (empty? queue)
                  [norm seen diags]
                  (let [k (first queue)
                        rest-q (subvec queue 1)]
                    (if (contains? seen k)
                      (recur rest-q seen norm diags)
                      (let [raw-decl (get lib k)
                            ndecl (normalize-decl raw-decl)
                            dname (decl-name ndecl)
                            new-diags
                            (cond
                              (nil? dname) diags
                              (not (valid-ident-kw? dname))
                              (conj diags
                                    (diag :yang.wgsl/invalid-identifier
                                          [:opts :library k]
                                          (str "Library declaration name must be a valid WGSL identifier keyword: "
                                               (pr-str dname))))
                              (not= dname k)
                              (conj diags
                                    (diag :yang.wgsl/invalid-options
                                          [:opts :library k]
                                          (str "Library key :" (name k)
                                               " does not match declaration name :"
                                               (name dname))))
                              :else diags)
                            refs (collect-decl-refs ndecl)
                            next-keys (sort-by name
                                               (filter #(and (contains? lib %)
                                                             (not (contains? module-names %))
                                                             (not (contains? seen %)))
                                                       refs))]
                        (recur (into rest-q next-keys)
                               (conj seen k)
                               (assoc norm k ndecl)
                               new-diags))))))]
          (if (seq mismatch-diags)
            {:decls module-decls :diagnostics mismatch-diags}
            ;; Build dependency graph over reachable library entries
            (let [deps (into {}
                             (map (fn [k]
                                    [k (into #{}
                                             (filter #(contains? reachable %))
                                             (collect-decl-refs (get norm-lib k)))]))
                             reachable)
                  dependents (reduce (fn [m [k ks]]
                                       (reduce (fn [m2 dep]
                                                 (update m2 dep (fnil conj #{}) k))
                                               m
                                               ks))
                                     {}
                                     deps)
                  in-deg (into {} (map (fn [[k ks]] [k (count ks)])) deps)
                  initial-ready (into #{} (keep (fn [[k d]] (when (zero? d) k))) in-deg)
                  ;; Kahn's algorithm with deterministic lexicographic tie-breaking
                  [sorted remaining-deg]
                  (loop [ready initial-ready
                         deg in-deg
                         out []]
                    (if (empty? ready)
                      [out deg]
                      (let [k (first (sort-by name ready))
                            ready1 (disj ready k)
                            [ready2 deg2]
                            (reduce (fn [[r d] dep-of-k]
                                      (let [nd (dec (get d dep-of-k))]
                                        [(if (zero? nd) (conj r dep-of-k) r)
                                         (assoc d dep-of-k nd)]))
                                    [ready1 deg]
                                    (get dependents k #{}))]
                        (recur ready2 deg2 (conj out k)))))]
              (if (< (count sorted) (count reachable))
                (let [cycle-nodes (sort-by name
                                           (keep (fn [[k d]] (when (pos? d) k))
                                                 remaining-deg))]
                  {:decls module-decls
                   :diagnostics
                   [(diag :yang.wgsl/cyclic-library
                          [:opts :library]
                          (str "Cyclic dependency in :library helpers: "
                               (str/join ", " (map #(str ":" (name %)) cycle-nodes))))]})
                {:decls (into (mapv #(get norm-lib %) sorted) module-decls)
                 :diagnostics []}))))))))


;; =============================================================================
;; Pass 3: Static Structural Validation
;; =============================================================================

(defn- validate-ident
  [k path diags]
  (if (valid-ident-kw? k)
    diags
    (conj diags (diag :yang.wgsl/invalid-identifier path
                      (str "Invalid WGSL identifier: " (pr-str k))))))


(defn- validate-attr-map
  "Validate a closed v1 parameter/field/return attribute map (`{:location N}`
   or `{:builtin b}`). Explicitly deferred v2+ attributes (`:align`, `:size`,
   `:interpolate`, `:invariant`) and builtins (`:frag_depth`) return
   `:yang.wgsl/unknown-form` per §2.5."
  [m path diags]
  (if-not (map? m)
    (conj diags (diag :yang.wgsl/invalid-attribute path
                      (str "Attribute specification must be a map: " (pr-str m))))
    (let [unknown (sort-by str (remove v1-attr-keys (keys m)))
          d1 (reduce (fn [ds k]
                       (if (contains? deferred-attr-keys k)
                         (conj ds (diag :yang.wgsl/unknown-form (conj path k)
                                        (str "Deferred v2+ attribute key: " (pr-str k))))
                         (conj ds (diag :yang.wgsl/invalid-attribute (conj path k)
                                        (str "Unsupported attribute key: " (pr-str k))))))
                     diags
                     unknown)
          has-loc? (contains? m :location)
          has-bi? (contains? m :builtin)
          d2 (if (and has-loc? has-bi?)
               (conj d1 (diag :yang.wgsl/invalid-attribute path
                              "Cannot combine :location and :builtin on the same item"))
               d1)
          d3 (if has-loc?
               (let [loc (:location m)]
                 (if (and (exact-int? loc) (>= loc 0))
                   d2
                   (conj d2 (diag :yang.wgsl/invalid-attribute (conj path :location)
                                  (str ":location must be a non-negative integer: " (pr-str loc))))))
               d2)
          d4 (if has-bi?
               (let [b (:builtin m)]
                 (cond
                   (contains? v1-builtins b) d3
                   (contains? deferred-builtins b)
                   (conj d3 (diag :yang.wgsl/unknown-form (conj path :builtin)
                                  (str "Deferred v2+ :builtin value: " (pr-str b))))
                   :else
                   (conj d3 (diag :yang.wgsl/invalid-attribute (conj path :builtin)
                                  (str "Unsupported :builtin value: " (pr-str b))))))
               d3)]
      d4)))


(defn- validate-type
  "Validate a WGSL type expression in `context`:
   - `:value` — normal value type (no void, no handles, no runtime arrays)
   - `:param` — function parameter (allows handles, no void, no runtime arrays)
   - `:struct-field-final` — final member of a struct (allows runtime array, no handles/void)
   - `:var-storage` — `var<storage, ...>` type (allows runtime array, no handles/void)
   - `:var-uniform` — `var<uniform>` type (no handles/void/runtime array)
   - `:var-handle` — handle `var` type (must be texture or sampler)"
  [t context path diags]
  (let [allow-handle? (contains? #{:param :var-handle} context)
        require-handle? (= context :var-handle)
        allow-runtime-array? (contains? #{:struct-field-final :var-storage} context)]
    (cond
      (nil? t)
      (conj diags (diag :yang.wgsl/unknown-form path "Type cannot be nil in this position"))

      (= t :void)
      (conj diags (diag :yang.wgsl/unknown-form path ":void is only valid as a function return type"))

      (keyword? t)
      (cond
        (contains? deferred-type-kws t)
        (conj diags (diag :yang.wgsl/unknown-form path
                          (str "Deferred v2+ type: " (pr-str t))))

        (contains? v1-componentless-vecs t)
        (conj diags (diag :yang.wgsl/unknown-form path
                          (str "Component-less vector " (pr-str t)
                               " is only valid as a :call constructor target")))

        (or (= t :sampler) (= t :texture-depth-2d))
        (if allow-handle?
          diags
          (conj diags (diag :yang.wgsl/unknown-form path
                            (str "Handle type " (pr-str t) " is not valid in this position"))))

        require-handle?
        (conj diags (diag :yang.wgsl/invalid-attribute path
                          (str "Handle var without :space requires a texture or sampler type, got: "
                               (pr-str t))))

        (or (contains? v1-scalar-types t)
            (contains? v1-vec-shorthands t)
            (contains? v1-mat-shorthands t))
        diags

        :else
        (validate-ident t path diags))

      (vector? t)
      (if (empty? t)
        (conj diags (diag :yang.wgsl/unknown-form path "Empty type vector"))
        (let [tag (first t)
              cnt (count t)]
          (cond
            (= tag :atomic)
            (conj diags (diag :yang.wgsl/unknown-form path "Atomic types are deferred in v1"))

            (contains? v1-vec-tags tag)
            (cond
              require-handle?
              (conj diags (diag :yang.wgsl/invalid-attribute path
                                "Handle var without :space requires a texture or sampler type"))
              (not= cnt 2)
              (conj diags (diag :yang.wgsl/invalid-arity path
                                (str "Vector type " (pr-str tag) " expects 1 element type")))
              (not (contains? v1-scalar-types (nth t 1)))
              (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                (str "Invalid vector element type: " (pr-str (nth t 1)))))
              :else diags)

            (= tag :vec)
            (cond
              require-handle?
              (conj diags (diag :yang.wgsl/invalid-attribute path
                                "Handle var without :space requires a texture or sampler type"))
              (not= cnt 3)
              (conj diags (diag :yang.wgsl/invalid-arity path
                                ":vec type expects [:vec scalar n]"))
              (not (contains? v1-scalar-types (nth t 1)))
              (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                (str "Invalid :vec element type: " (pr-str (nth t 1)))))
              (not (contains? #{2 3 4} (nth t 2)))
              (conj diags (diag :yang.wgsl/invalid-literal (conj path 2)
                                (str "Invalid :vec width (must be 2, 3, or 4): " (pr-str (nth t 2)))))
              :else diags)

            (contains? v1-mat-tags tag)
            (cond
              require-handle?
              (conj diags (diag :yang.wgsl/invalid-attribute path
                                "Handle var without :space requires a texture or sampler type"))
              (not= cnt 2)
              (conj diags (diag :yang.wgsl/invalid-arity path
                                (str "Matrix type " (pr-str tag) " expects 1 element type")))
              (not= :f32 (nth t 1))
              (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                (str "Only :f32 matrices are supported in v1: " (pr-str (nth t 1)))))
              :else diags)

            (= tag :array)
            (cond
              require-handle?
              (conj diags (diag :yang.wgsl/invalid-attribute path
                                "Handle var without :space requires a texture or sampler type"))
              (= cnt 2)
              (let [d1 (if allow-runtime-array?
                         diags
                         (conj diags (diag :yang.wgsl/invalid-runtime-array path
                                           "Runtime-sized [:array T] is only allowed directly on var<storage> or as the final member of a storage-bound struct")))]
                (validate-type (nth t 1) :value (conj path 1) d1))
              (= cnt 3)
              (let [d1 (validate-type (nth t 1) :value (conj path 1) diags)
                    len (nth t 2)]
                (if (and (exact-int? len) (pos? len))
                  d1
                  (conj d1 (diag :yang.wgsl/invalid-literal (conj path 2)
                                 (str "Fixed array length must be a positive integer: " (pr-str len))))))
              :else
              (conj diags (diag :yang.wgsl/invalid-arity path
                                ":array expects [:array T] or [:array T N]")))

            (= tag :texture-2d)
            (cond
              (not allow-handle?)
              (conj diags (diag :yang.wgsl/unknown-form path
                                "Texture type is not valid in this position"))
              (not= cnt 2)
              (conj diags (diag :yang.wgsl/invalid-arity path
                                ":texture-2d expects [:texture-2d :f32]"))
              (not= :f32 (nth t 1))
              (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                (str "Only [:texture-2d :f32] is supported in v1: " (pr-str (nth t 1)))))
              :else diags)

            (= tag :texture-storage-2d)
            (cond
              (not allow-handle?)
              (conj diags (diag :yang.wgsl/unknown-form path
                                "Storage texture type is not valid in this position"))
              (not= cnt 3)
              (conj diags (diag :yang.wgsl/invalid-arity path
                                ":texture-storage-2d expects [:texture-storage-2d format access]"))
              :else
              (let [fmt (nth t 1)
                    acc (nth t 2)
                    d1 (if (contains? v1-storage-texel-formats fmt)
                         diags
                         (conj diags (diag :yang.wgsl/invalid-attribute (conj path 1)
                                           (str "Unsupported storage texture format: " (pr-str fmt)))))
                    d2 (if (contains? v1-storage-texture-access acc)
                         d1
                         (conj d1 (diag :yang.wgsl/invalid-attribute (conj path 2)
                                        (str "Unsupported storage texture access: " (pr-str acc)))))]
                d2))

            :else
            (conj diags (diag :yang.wgsl/unknown-form path
                              (str "Unknown or deferred type form: " (pr-str tag)))))))

      :else
      (conj diags (diag :yang.wgsl/unknown-form path
                        (str "Invalid type expression: " (pr-str t)))))))


(defn- lvalue-expr?
  "True when `expr` is a valid assignable lvalue (identifier, member access,
   or index chain rooted at an identifier)."
  [expr]
  (cond
    (keyword? expr) true
    (and (vector? expr) (contains? #{:. :nth} (first expr)) (= 3 (count expr)))
    (lvalue-expr? (nth expr 1))
    :else false))


(defn- validate-expr
  [expr path diags]
  (cond
    (boolean? expr) diags

    (number? expr)
    (if (finite-number? expr)
      diags
      (conj diags (diag :yang.wgsl/invalid-literal path
                        (str "Non-finite numeric literal: " (pr-str expr)))))

    (keyword? expr)
    (validate-ident expr path diags)

    (vector? expr)
    (if (empty? expr)
      (conj diags (diag :yang.wgsl/unknown-form path "Empty vector in expression position"))
      (let [tag (first expr)
            cnt (count expr)]
        (if-not (keyword? tag)
          (conj diags (diag :yang.wgsl/unknown-form path
                            (str "Non-form vector in expression position: " (pr-str expr))))
          (cond
            (= tag :i32)
            (if (not= cnt 2)
              (conj diags (diag :yang.wgsl/invalid-arity path ":i32 literal expects 1 argument"))
              (let [n (nth expr 1)]
                (if (and (exact-int? n) (<= i32-min n i32-max))
                  diags
                  (conj diags (diag :yang.wgsl/invalid-literal (conj path 1)
                                    (str ":i32 literal out of range or not an integer: " (pr-str n)))))))

            (= tag :u32)
            (if (not= cnt 2)
              (conj diags (diag :yang.wgsl/invalid-arity path ":u32 literal expects 1 argument"))
              (let [n (nth expr 1)]
                (if (and (exact-int? n) (<= 0 n u32-max))
                  diags
                  (conj diags (diag :yang.wgsl/invalid-literal (conj path 1)
                                    (str ":u32 literal out of range or not an integer: " (pr-str n)))))))

            (= tag :f32)
            (if (not= cnt 2)
              (conj diags (diag :yang.wgsl/invalid-arity path ":f32 literal expects 1 argument"))
              (let [n (nth expr 1)]
                (if (and (finite-number? n) (hfloat/finite? (f32-round n)))
                  diags
                  (conj diags (diag :yang.wgsl/invalid-literal (conj path 1)
                                    (str ":f32 literal is non-finite or overflows binary32: "
                                         (pr-str n)))))))

            (= tag :f32-lit)
            (if (not= cnt 2)
              (conj diags (diag :yang.wgsl/invalid-arity path ":f32-lit expects 1 string argument"))
              (let [s (nth expr 1)]
                (if (valid-f32-lit-str? s)
                  diags
                  (conj diags (diag :yang.wgsl/invalid-literal (conj path 1)
                                    (str "Invalid :f32-lit decimal literal: " (pr-str s)))))))

            (contains? v1-unary-ops tag)
            (if (not= cnt 2)
              (conj diags (diag :yang.wgsl/invalid-arity path
                                (str "Unary " (pr-str tag) " expects 1 operand")))
              (validate-expr (nth expr 1) (conj path 1) diags))

            (contains? v1-binary-ops tag)
            (let [nary? (contains? v1-nary-ops tag)]
              (if (or (< cnt 3) (and (not nary?) (> cnt 3)))
                (conj diags (diag :yang.wgsl/invalid-arity path
                                  (str "Operator " (pr-str tag)
                                       (if nary? " expects at least 2 operands" " expects 2 operands"))))
                (reduce (fn [ds i]
                          (validate-expr (nth expr i) (conj path i) ds))
                        diags
                        (range 1 cnt))))

            (= tag :.)
            (if (not= cnt 3)
              (conj diags (diag :yang.wgsl/invalid-arity path
                                ":. member access is strictly binary [:. expr :field]"))
              (-> diags
                  (#(validate-expr (nth expr 1) (conj path 1) %))
                  (#(validate-ident (nth expr 2) (conj path 2) %))))

            (= tag :nth)
            (if (not= cnt 3)
              (conj diags (diag :yang.wgsl/invalid-arity path
                                ":nth indexing expects [:nth expr idx]"))
              (-> diags
                  (#(validate-expr (nth expr 1) (conj path 1) %))
                  (#(validate-expr (nth expr 2) (conj path 2) %))))

            (= tag :call)
            (if (< cnt 2)
              (conj diags (diag :yang.wgsl/invalid-arity path ":call expects a target"))
              (let [target (nth expr 1)
                    d1 (cond
                         (keyword? target)
                         (cond
                           (or (contains? deferred-call-targets target)
                               (contains? deferred-type-kws target))
                           (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                             (str "Deferred v2+ call target: " (pr-str target))))

                           (or (contains? v1-componentless-vecs target)
                               (contains? v1-scalar-types target)
                               (contains? v1-vec-shorthands target)
                               (contains? v1-mat-shorthands target))
                           diags

                           (or (= target :void) (= target :sampler) (= target :texture-depth-2d))
                           (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                             (str "Non-constructible call target: " (pr-str target))))

                           :else
                           (validate-ident target (conj path 1) diags))

                         (vector? target)
                         (validate-type target :value (conj path 1) diags)

                         :else
                         (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                           (str "Invalid :call target: " (pr-str target)))))]
                (reduce (fn [ds i]
                          (validate-expr (nth expr i) (conj path i) ds))
                        d1
                        (range 2 cnt))))

            :else
            (conj diags (diag :yang.wgsl/unknown-form path
                              (str "Unknown or deferred expression form: " (pr-str tag))))))))

    :else
    (conj diags (diag :yang.wgsl/unknown-form path
                      (str "Invalid expression (nil, seq, or unsupported value): " (pr-str expr))))))


(def ^:private for-step-tags
  (into #{:set! :++ :-- :expr} (keys v1-compound-assign-ops)))


(def ^:private for-init-tags
  (into #{:var :let :var-decl} for-step-tags))


(defn- switch-selector-key
  "Canonical deduplication key for a validated non-default switch selector."
  [sel]
  (cond
    (keyword? sel) [:id sel]
    (and (vector? sel) (= 2 (count sel)) (contains? #{:i32 :u32} (first sel)))
    [(first sel) (nth sel 1)]
    :else nil))


(defn- validate-switch-selector
  [sel path diags]
  (cond
    (= sel :default) diags
    (keyword? sel) (validate-ident sel path diags)
    (and (vector? sel) (contains? #{:i32 :u32} (first sel)))
    (validate-expr sel path diags)
    :else
    (conj diags (diag :yang.wgsl/unknown-form path
                      (str "Invalid :switch case selector: " (pr-str sel))))))


(declare validate-stmts)


(defn- validate-stmt
  [stmt path diags]
  (if-not (and (vector? stmt) (pos? (count stmt)) (keyword? (first stmt)))
    (conj diags (diag :yang.wgsl/unknown-form path
                      (str "Invalid statement form: " (pr-str stmt))))
    (let [tag (first stmt)
          cnt (count stmt)]
      (cond
        (contains? #{:let :var} tag)
        (case cnt
          3 (-> diags
                (#(validate-ident (nth stmt 1) (conj path 1) %))
                (#(validate-expr (nth stmt 2) (conj path 2) %)))
          4 (-> diags
                (#(validate-ident (nth stmt 1) (conj path 1) %))
                (#(validate-type (nth stmt 2) :value (conj path 2) %))
                (#(validate-expr (nth stmt 3) (conj path 3) %)))
          (conj diags (diag :yang.wgsl/invalid-arity path
                            (str (pr-str tag) " expects 2 or 3 arguments"))))

        (= tag :var-decl)
        (if (not= cnt 3)
          (conj diags (diag :yang.wgsl/invalid-arity path
                            ":var-decl expects [:var-decl name type]"))
          (-> diags
              (#(validate-ident (nth stmt 1) (conj path 1) %))
              (#(validate-type (nth stmt 2) :value (conj path 2) %))))

        (or (= tag :set!) (contains? v1-compound-assign-ops tag))
        (if (not= cnt 3)
          (conj diags (diag :yang.wgsl/invalid-arity path
                            (str (pr-str tag) " expects [op target expr]")))
          (let [target (nth stmt 1)
                d1 (if (lvalue-expr? target)
                     (validate-expr target (conj path 1) diags)
                     (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                       (str "Invalid assignment target: " (pr-str target)))))]
            (validate-expr (nth stmt 2) (conj path 2) d1)))

        (contains? v1-inc-dec-ops tag)
        (if (not= cnt 2)
          (conj diags (diag :yang.wgsl/invalid-arity path
                            (str (pr-str tag) " expects [op target]")))
          (let [target (nth stmt 1)]
            (if (lvalue-expr? target)
              (validate-expr target (conj path 1) diags)
              (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                (str "Invalid increment/decrement target: " (pr-str target)))))))

        (= tag :expr)
        (if (not= cnt 2)
          (conj diags (diag :yang.wgsl/invalid-arity path ":expr expects [:expr [:call ...]]"))
          (let [e (nth stmt 1)]
            (if (and (vector? e) (= :call (first e)))
              (let [d1 (validate-expr e (conj path 1) diags)
                    target (when (>= (count e) 2) (nth e 1))]
                ;; Type-vector constructors (e.g. [:vec2 :f32], [:array :f32 5])
                ;; can never be shadowed by a user :fn. Keyword targets are
                ;; checked in cross-declaration validation after :library splicing.
                (if (vector? target)
                  (conj d1 (diag :yang.wgsl/invalid-statement (conj path 1)
                                 (str "Type constructor cannot be used as an :expr statement: "
                                      (pr-str target))))
                  d1))
              (conj diags (diag :yang.wgsl/invalid-statement path
                                (str ":expr statement requires a [:call ...] expression, got: "
                                     (pr-str e)))))))

        (= tag :if)
        (if (or (< cnt 3) (> cnt 4))
          (conj diags (diag :yang.wgsl/invalid-arity path
                            ":if expects [:if test then-stmts] or [:if test then-stmts else-stmts]"))
          (let [d1 (validate-expr (nth stmt 1) (conj path 1) diags)
                then-s (nth stmt 2)
                d2 (if (block-seq? then-s)
                     (validate-stmts then-s (conj path 2) d1)
                     (conj d1 (diag :yang.wgsl/unknown-form (conj path 2)
                                    ":if then-branch must be a statement list")))]
            (if (= cnt 3)
              d2
              (let [else-s (nth stmt 3)]
                (cond
                  (nil? else-s) d2
                  (and (vector? else-s) (= :if (first else-s)))
                  (validate-stmt else-s (conj path 3) d2)
                  (block-seq? else-s)
                  (validate-stmts else-s (conj path 3) d2)
                  :else
                  (conj d2 (diag :yang.wgsl/unknown-form (conj path 3)
                                 ":if else-branch must be a statement list, [:if ...], or nil")))))))

        (= tag :for)
        (if (< cnt 4)
          (conj diags (diag :yang.wgsl/invalid-arity path
                            ":for expects [:for init cond step & body]"))
          (let [init-s (nth stmt 1)
                cond-e (nth stmt 2)
                step-s (nth stmt 3)
                d1 (cond
                     (nil? init-s) diags
                     (and (vector? init-s) (contains? for-init-tags (first init-s)))
                     (validate-stmt init-s (conj path 1) diags)
                     :else
                     (conj diags (diag :yang.wgsl/unknown-form (conj path 1)
                                       (str "Invalid :for init clause: " (pr-str init-s)))))
                d2 (if (some? cond-e)
                     (validate-expr cond-e (conj path 2) d1)
                     d1)
                d3 (cond
                     (nil? step-s) d2
                     (and (vector? step-s) (contains? for-step-tags (first step-s)))
                     (validate-stmt step-s (conj path 3) d2)
                     :else
                     (conj d2 (diag :yang.wgsl/unknown-form (conj path 3)
                                    (str "Invalid :for step clause: " (pr-str step-s)))))]
            (validate-stmts (subvec stmt 4) (conj path :body) d3)))

        (= tag :while)
        (if (< cnt 2)
          (conj diags (diag :yang.wgsl/invalid-arity path
                            ":while expects [:while cond & body]"))
          (-> diags
              (#(validate-expr (nth stmt 1) (conj path 1) %))
              (#(validate-stmts (subvec stmt 2) (conj path :body) %))))

        (= tag :switch)
        (if (< cnt 3)
          (conj diags (diag :yang.wgsl/invalid-arity path
                            ":switch expects [:switch expr clause ...]"))
          (let [d1 (validate-expr (nth stmt 1) (conj path 1) diags)
                [d2 default-count _]
                (reduce
                  (fn [[ds def-cnt seen-cases] i]
                    (let [clause (nth stmt i)
                          cpath (conj path i)]
                      (if-not (and (vector? clause) (>= (count clause) 1))
                        [(conj ds (diag :yang.wgsl/unknown-form cpath
                                        "Invalid :switch clause (must be a vector)"))
                         def-cnt
                         seen-cases]
                        (let [sel (first clause)
                              selectors (cond
                                          (= sel :default) [[:default (conj cpath 0)]]
                                          (and (vector? sel) (not (contains? #{:i32 :u32} (first sel))))
                                          (if (empty? sel)
                                            :empty
                                            (mapv (fn [j] [(nth sel j) (conj cpath 0 j)])
                                                  (range (count sel))))
                                          :else [[sel (conj cpath 0)]])]
                          (if (= selectors :empty)
                            [(validate-stmts (subvec clause 1)
                                             (conj cpath :body)
                                             (conj ds (diag :yang.wgsl/invalid-arity (conj cpath 0)
                                                            ":switch selector vector cannot be empty")))
                             def-cnt
                             seen-cases]
                            (let [[ds-sel def-cnt' seen-cases']
                                  (reduce
                                    (fn [[dds dc sc] [s spath]]
                                      (let [dds1 (validate-switch-selector s spath dds)]
                                        (if (= s :default)
                                          [dds1 (inc dc) sc]
                                          (let [skey (switch-selector-key s)]
                                            (if (and skey (contains? sc skey))
                                              [(conj dds1 (diag :yang.wgsl/duplicate-case spath
                                                                (str "Duplicate :switch case selector: "
                                                                     (pr-str s))))
                                               dc
                                               sc]
                                              [dds1 dc (if skey (conj sc skey) sc)])))))
                                    [ds def-cnt seen-cases]
                                    selectors)
                                  ds-body (validate-stmts (subvec clause 1) (conj cpath :body) ds-sel)]
                              [ds-body def-cnt' seen-cases']))))))
                  [d1 0 #{}]
                  (range 2 cnt))]
            (cond
              (zero? default-count)
              (conj d2 (diag :yang.wgsl/invalid-statement path
                             ":switch requires a :default clause"))
              (> default-count 1)
              (conj d2 (diag :yang.wgsl/invalid-statement path
                             ":switch must have exactly one :default selector"))
              :else d2)))

        (contains? #{:break :continue :discard} tag)
        (if (= cnt 1)
          diags
          (conj diags (diag :yang.wgsl/invalid-arity path
                            (str (pr-str tag) " takes no arguments"))))

        (= tag :return)
        (case cnt
          1 diags
          2 (validate-expr (nth stmt 1) (conj path 1) diags)
          (conj diags (diag :yang.wgsl/invalid-arity path
                            ":return expects 0 or 1 argument")))

        :else
        (conj diags (diag :yang.wgsl/unknown-form path
                          (str "Unknown or deferred statement form: " (pr-str tag))))))))


(defn- validate-stmts
  [stmts path diags]
  (reduce (fn [ds i]
            (validate-stmt (nth stmts i) (conj path i) ds))
          diags
          (range (count stmts))))


(defn- validate-decl-local
  "Validate a single normalized top-level declaration in isolation (cross-
   declaration checks run in a second pass over the collected symbol table)."
  [decl idx diags]
  (let [path [:decls idx]]
    (if-not (and (vector? decl) (pos? (count decl)) (keyword? (first decl)))
      (conj diags (diag :yang.wgsl/unknown-form path
                        (str "Invalid top-level declaration: " (pr-str decl))))
      (let [tag (first decl)
            cnt (count decl)]
        (cond
          (not (contains? v1-decl-tags tag))
          (conj diags (diag :yang.wgsl/unknown-form path
                            (str "Unknown or deferred top-level declaration: " (pr-str tag))))

          (= tag :const)
          (case cnt
            3 (-> diags
                  (#(validate-ident (nth decl 1) (conj path 1) %))
                  (#(validate-expr (nth decl 2) (conj path 2) %)))
            4 (-> diags
                  (#(validate-ident (nth decl 1) (conj path 1) %))
                  (#(validate-type (nth decl 2) :value (conj path 2) %))
                  (#(validate-expr (nth decl 3) (conj path 3) %)))
            (conj diags (diag :yang.wgsl/invalid-arity path
                              ":const expects [:const name expr] or [:const name type expr]")))

          (= tag :struct)
          (if (not= cnt 3)
            (conj diags (diag :yang.wgsl/invalid-arity path
                              ":struct expects [:struct name fields]"))
            (let [d1 (validate-ident (nth decl 1) (conj path 1) diags)
                  fields (nth decl 2)]
              (if-not (and (vector? fields) (pos? (count fields)))
                (conj d1 (diag :yang.wgsl/invalid-arity (conj path 2)
                               ":struct fields must be a non-empty vector"))
                (let [n (count fields)]
                  (first
                    (reduce
                      (fn [[ds seen-fields seen-locs seen-bis] i]
                        (let [f (nth fields i)
                              fpath (conj path 2 i)]
                          (if-not (and (vector? f) (<= 2 (count f) 3))
                            [(conj ds (diag :yang.wgsl/invalid-arity fpath
                                            "Struct field must be [name type] or [name type attr-map]"))
                             seen-fields seen-locs seen-bis]
                            (let [fname (nth f 0)
                                  ftype (nth f 1)
                                  fattr (when (= 3 (count f)) (nth f 2))
                                  tctx (if (= i (dec n)) :struct-field-final :value)
                                  ds1 (-> ds
                                          (#(validate-ident fname (conj fpath 0) %))
                                          (#(validate-type ftype tctx (conj fpath 1) %)))
                                  ds2 (if (and (keyword? fname) (contains? seen-fields fname))
                                        (conj ds1 (diag :yang.wgsl/duplicate-name (conj fpath 0)
                                                        (str "Duplicate struct field name: :" (name fname))))
                                        ds1)
                                  ds3 (if (= 3 (count f))
                                        (validate-attr-map fattr (conj fpath 2) ds2)
                                        ds2)
                                  loc (when (map? fattr) (:location fattr))
                                  bi (when (map? fattr) (:builtin fattr))
                                  ds4 (if (and (exact-int? loc) (contains? seen-locs loc))
                                        (conj ds3 (diag :yang.wgsl/duplicate-location (conj fpath 2 :location)
                                                        (str "Duplicate @location(" loc ") in struct")))
                                        ds3)
                                  ds5 (if (and (keyword? bi) (contains? seen-bis bi))
                                        (conj ds4 (diag :yang.wgsl/invalid-attribute (conj fpath 2 :builtin)
                                                        (str "Duplicate @builtin(" (name bi) ") in struct")))
                                        ds4)]
                              [ds5
                               (if (keyword? fname) (conj seen-fields fname) seen-fields)
                               (if (exact-int? loc) (conj seen-locs loc) seen-locs)
                               (if (keyword? bi) (conj seen-bis bi) seen-bis)]))))
                      [d1 #{} #{} #{}]
                      (range n)))))))

          (= tag :var)
          (if (not= cnt 4)
            (conj diags (diag :yang.wgsl/invalid-arity path
                              ":var declaration expects [:var opts name type]"))
            (let [opts (nth decl 1)
                  vname (nth decl 2)
                  vtype (nth decl 3)
                  d1 (validate-ident vname (conj path 2) diags)]
              (if-not (map? opts)
                (conj d1 (diag :yang.wgsl/invalid-attribute (conj path 1)
                               ":var options must be a map"))
                (let [unknown (sort-by str (remove v1-var-opt-keys (keys opts)))
                      d2 (reduce (fn [ds k]
                                   (conj ds (diag :yang.wgsl/invalid-attribute (conj path 1 k)
                                                  (str "Unsupported :var option key: " (pr-str k)))))
                                 d1
                                 unknown)
                      g (:group opts)
                      b (:binding opts)
                      sp (:space opts)
                      acc (:access opts)
                      d3 (if (and (exact-int? g) (>= g 0))
                           d2
                           (conj d2 (diag :yang.wgsl/invalid-attribute (conj path 1 :group)
                                          (str ":var :group must be a non-negative integer: " (pr-str g)))))
                      d4 (if (and (exact-int? b) (>= b 0))
                           d3
                           (conj d3 (diag :yang.wgsl/invalid-attribute (conj path 1 :binding)
                                          (str ":var :binding must be a non-negative integer: " (pr-str b)))))
                      d5 (cond
                           (nil? sp) d4
                           (contains? #{:uniform :storage} sp) d4
                           (= sp :workgroup)
                           (conj d4 (diag :yang.wgsl/unknown-form (conj path 1 :space)
                                          "Workgroup memory (var<workgroup>) is deferred in v1"))
                           :else
                           (conj d4 (diag :yang.wgsl/invalid-attribute (conj path 1 :space)
                                          (str "Unsupported :var :space: " (pr-str sp)))))
                      d6 (cond
                           (nil? acc) d5
                           (not= sp :storage)
                           (conj d5 (diag :yang.wgsl/invalid-attribute (conj path 1 :access)
                                          ":access is only valid when :space is :storage"))
                           (not (contains? v1-storage-var-access acc))
                           (conj d5 (diag :yang.wgsl/invalid-attribute (conj path 1 :access)
                                          (str "Unsupported storage :access: " (pr-str acc))))
                           :else d5)
                      tctx (case sp
                             :storage :var-storage
                             :uniform :var-uniform
                             nil :var-handle
                             :value)]
                  (validate-type vtype tctx (conj path 3) d6)))))

          (= tag :fn)
          (if (< cnt 5)
            (conj diags (diag :yang.wgsl/invalid-arity path
                              ":fn expects [:fn name params ret & body]"))
            (let [{:keys [fn-name params ret opts body]} (parse-norm-fn-parts decl)
                  d1 (validate-ident fn-name (conj path 1) diags)
                  d2 (if-not (vector? params)
                       (conj d1 (diag :yang.wgsl/unknown-form (conj path 2)
                                      ":fn params must be a vector"))
                       (first
                         (reduce
                           (fn [[ds seen-p] i]
                             (let [p (nth params i)
                                   ppath (conj path 2 i)]
                               (if-not (and (vector? p) (<= 2 (count p) 3))
                                 [(conj ds (diag :yang.wgsl/invalid-arity ppath
                                                 ":fn parameter must be [name type] or [name type attr-map]"))
                                  seen-p]
                                 (let [pname (nth p 0)
                                       ptype (nth p 1)
                                       pattr (when (= 3 (count p)) (nth p 2))
                                       ds1 (-> ds
                                               (#(validate-ident pname (conj ppath 0) %))
                                               (#(validate-type ptype :param (conj ppath 1) %)))
                                       ds2 (if (and (keyword? pname) (contains? seen-p pname))
                                             (conj ds1 (diag :yang.wgsl/duplicate-name (conj ppath 0)
                                                             (str "Duplicate parameter name: :" (name pname))))
                                             ds1)
                                       ds3 (if (= 3 (count p))
                                             (let [d-attr (validate-attr-map pattr (conj ppath 2) ds2)]
                                               (if (and (map? pattr) (seq pattr) (nil? (:stage opts)))
                                                 (conj d-attr (diag :yang.wgsl/invalid-attribute (conj ppath 2)
                                                                    "Parameter attributes are only valid on staged entry points"))
                                                 d-attr))
                                             ds2)]
                                   [ds3 (if (keyword? pname) (conj seen-p pname) seen-p)]))))
                           [d1 #{}]
                           (range (count params)))))
                  d3 (cond
                       (void-return? ret) d2
                       (return-with-attr? ret)
                       (-> d2
                           (#(validate-type (first ret) :value (conj path 3 0) %))
                           (#(validate-attr-map (second ret) (conj path 3 1) %)))
                       :else
                       (validate-type ret :value (conj path 3) d2))
                  d4 (if (nil? opts)
                       d3
                       (let [unknown (sort-by str (remove v1-fn-opt-keys (keys opts)))
                             stage (:stage opts)
                             ws (:workgroup-size opts)
                             ds1 (reduce (fn [ds k]
                                           (conj ds (diag :yang.wgsl/invalid-attribute (conj path 4 k)
                                                          (str "Unsupported :fn option key: " (pr-str k)))))
                                         d3
                                         unknown)
                             ds2 (if (and (contains? opts :stage)
                                          (not (contains? v1-stages stage)))
                                   (conj ds1 (diag :yang.wgsl/invalid-attribute (conj path 4 :stage)
                                                   (str "Invalid :stage: " (pr-str stage))))
                                   ds1)
                             ds3 (cond
                                   (contains? opts :workgroup-size)
                                   (let [a (if (not= stage :compute)
                                             (conj ds2 (diag :yang.wgsl/invalid-attribute (conj path 4 :workgroup-size)
                                                             ":workgroup-size is only valid when :stage is :compute"))
                                             ds2)]
                                     (if (and (vector? ws)
                                              (= 3 (count ws))
                                              (every? #(and (exact-int? %) (pos? %)) ws))
                                       a
                                       (conj a (diag :yang.wgsl/invalid-attribute (conj path 4 :workgroup-size)
                                                     (str ":workgroup-size must be [x y z] of positive integers: "
                                                          (pr-str ws))))))
                                   (= stage :compute)
                                   (conj ds2 (diag :yang.wgsl/invalid-attribute (conj path 4)
                                                   ":compute entry point requires :workgroup-size [x y z]"))
                                   :else ds2)
                             ds4 (if (and (= stage :compute) (not (void-return? ret)))
                                   (conj ds3 (diag :yang.wgsl/invalid-attribute (conj path 3)
                                                   ":compute entry point must have :void or nil return type"))
                                   ds3)]
                         ds4))
                  d5 (if (and (return-with-attr? ret) (nil? (:stage opts)))
                       (conj d4 (diag :yang.wgsl/invalid-attribute (conj path 3 1)
                                      "Return attribute is only valid on staged entry points"))
                       d4)
                  d6 (if (and (empty? body) (not (void-return? ret)))
                       (conj d5 (diag :yang.wgsl/invalid-arity (conj path :body)
                                      "Non-void function must have a non-empty body"))
                       d5)]
              (validate-stmts body (conj path :body) d6))))))))


;; =============================================================================
;; Cross-Declaration Structural Validation (O(V+E) Memoized Struct Graphs)
;; =============================================================================

(defn- bool-type?
  [t]
  (or (= t :bool)
      (and (vector? t)
           (or (and (contains? v1-vec-tags (first t)) (= :bool (second t)))
               (and (= :vec (first t)) (= :bool (second t)))))))


(defn- direct-runtime-array?
  [t]
  (and (vector? t) (= :array (first t)) (= 2 (count t))))


(defn- struct-has-runtime-array?
  [fields]
  (boolean (some #(direct-runtime-array? (nth % 1)) fields)))


(defn- type-uses-struct-set?
  "True if type `t` references any struct name in `target-structs`."
  [t target-structs]
  (cond
    (keyword? t) (contains? target-structs t)
    (and (vector? t) (= :array (first t)) (>= (count t) 2))
    (type-uses-struct-set? (nth t 1) target-structs)
    (return-with-attr? t)
    (type-uses-struct-set? (first t) target-structs)
    :else false))


(defn- check-type-resolved
  "Verify every non-builtin type keyword inside `t` names a declared `:struct`
   in `structs` (retaining forward references)."
  [t structs path diags]
  (cond
    (nil? t) diags
    (keyword? t)
    (if (or (builtin-non-struct-type-kw? t) (contains? structs t))
      diags
      (conj diags (diag :yang.wgsl/unknown-type path
                        (str "Unknown type (not a v1 builtin or declared struct): :" (name t)))))
    (vector? t)
    (if (return-with-attr? t)
      (check-type-resolved (first t) structs (conj path 0) diags)
      (if (and (= :array (first t)) (>= (count t) 2))
        (check-type-resolved (nth t 1) structs (conj path 1) diags)
        diags))
    :else diags))


(defn- check-expr-cross
  "Cross-declaration validation on expressions (shared across statements AND
   `:const` initializers):
   - refuses constructing any struct containing a runtime-sized array,
   - resolves any type-vector constructor target against declared structs."
  [e rt-structs structs path diags]
  (if-not (vector? e)
    diags
    (case (first e)
      :call
      (let [target (when (>= (count e) 2) (nth e 1))
            d1 (if (or (and (keyword? target) (contains? rt-structs target))
                       (and (vector? target) (type-uses-struct-set? target rt-structs)))
                 (conj diags (diag :yang.wgsl/invalid-runtime-array (conj path 1)
                                   "Cannot construct a type containing a runtime-sized array"))
                 diags)
            d2 (if (vector? target)
                 (check-type-resolved target structs (conj path 1) d1)
                 d1)]
        (reduce (fn [d i] (check-expr-cross (nth e i) rt-structs structs (conj path i) d))
                d2
                (range 2 (count e))))
      (:i32 :u32 :f32 :f32-lit) diags
      :. (if (>= (count e) 2)
           (check-expr-cross (nth e 1) rt-structs structs (conj path 1) diags)
           diags)
      (reduce (fn [d i] (check-expr-cross (nth e i) rt-structs structs (conj path i) d))
              diags
              (range 1 (count e))))))


(defn- check-stmt-cross
  "Cross-declaration validation on statements: runtime-sized struct refusal,
   declared-struct type resolution, and statement-capability checks for `:expr`
   calls (respecting module/library `:fn` shadowing of predeclared builtins)."
  [stmt rt-structs structs fn-names path diags]
  (if-not (and (vector? stmt) (keyword? (first stmt)))
    diags
    (let [tag (first stmt)]
      (if (or (= tag :set!) (contains? v1-compound-assign-ops tag))
        (-> diags
            (#(check-expr-cross (nth stmt 1) rt-structs structs (conj path 1) %))
            (#(check-expr-cross (nth stmt 2) rt-structs structs (conj path 2) %)))
        (case tag
          (:let :var)
          (let [d1 (if (= 4 (count stmt))
                     (let [t (nth stmt 2)
                           a (if (type-uses-struct-set? t rt-structs)
                               (conj diags (diag :yang.wgsl/invalid-runtime-array (conj path 2)
                                                 "Local variable cannot hold a struct with a runtime-sized array"))
                               diags)]
                       (check-type-resolved t structs (conj path 2) a))
                     diags)]
            (check-expr-cross (peek stmt) rt-structs structs (conj path (dec (count stmt))) d1))

          :var-decl
          (let [t (nth stmt 2)
                d1 (if (type-uses-struct-set? t rt-structs)
                     (conj diags (diag :yang.wgsl/invalid-runtime-array (conj path 2)
                                       "Local variable cannot hold a struct with a runtime-sized array"))
                     diags)]
            (check-type-resolved t structs (conj path 2) d1))

          (:++ :--)
          (check-expr-cross (nth stmt 1) rt-structs structs (conj path 1) diags)

          :expr
          (let [e (nth stmt 1)
                d1 (check-expr-cross e rt-structs structs (conj path 1) diags)
                target (when (and (vector? e) (= :call (first e)) (>= (count e) 2))
                         (nth e 1))]
            (cond
              (and (keyword? target) (contains? structs target))
              (conj d1 (diag :yang.wgsl/invalid-statement (conj path 1)
                             (str "Struct constructor :" (name target)
                                  " cannot be used as an :expr statement")))

              (and (must-use-predeclared-target? target)
                   (not (contains? fn-names target)))
              (conj d1 (diag :yang.wgsl/invalid-statement (conj path 1)
                             (str "Value-producing constructor or @must_use builtin cannot be used as an :expr statement: "
                                  (pr-str target))))

              :else d1))

          :return
          (if (= 2 (count stmt))
            (check-expr-cross (nth stmt 1) rt-structs structs (conj path 1) diags)
            diags)

          :if
          (let [d1 (check-expr-cross (nth stmt 1) rt-structs structs (conj path 1) diags)
                d2 (reduce (fn [d i]
                             (check-stmt-cross (nth (nth stmt 2) i)
                                               rt-structs structs fn-names
                                               (conj path 2 i)
                                               d))
                           d1
                           (range (count (nth stmt 2))))]
            (if (= 4 (count stmt))
              (let [el (nth stmt 3)]
                (cond
                  (nil? el) d2
                  (and (vector? el) (= :if (first el)))
                  (check-stmt-cross el rt-structs structs fn-names (conj path 3) d2)
                  (vector? el)
                  (reduce (fn [d i]
                            (check-stmt-cross (nth el i)
                                              rt-structs structs fn-names
                                              (conj path 3 i)
                                              d))
                          d2
                          (range (count el)))
                  :else d2))
              d2))

          :for
          (let [d1 (if (some? (nth stmt 1))
                     (check-stmt-cross (nth stmt 1) rt-structs structs fn-names (conj path 1) diags)
                     diags)
                d2 (if (some? (nth stmt 2))
                     (check-expr-cross (nth stmt 2) rt-structs structs (conj path 2) d1)
                     d1)
                d3 (if (some? (nth stmt 3))
                     (check-stmt-cross (nth stmt 3) rt-structs structs fn-names (conj path 3) d2)
                     d2)]
            (reduce (fn [d i]
                      (check-stmt-cross (nth stmt i) rt-structs structs fn-names (conj path i) d))
                    d3
                    (range 4 (count stmt))))

          :while
          (let [d1 (check-expr-cross (nth stmt 1) rt-structs structs (conj path 1) diags)]
            (reduce (fn [d i]
                      (check-stmt-cross (nth stmt i) rt-structs structs fn-names (conj path i) d))
                    d1
                    (range 2 (count stmt))))

          :switch
          (let [d1 (check-expr-cross (nth stmt 1) rt-structs structs (conj path 1) diags)]
            (reduce (fn [d i]
                      (let [clause (nth stmt i)]
                        (reduce (fn [dd j]
                                  (check-stmt-cross (nth clause j)
                                                    rt-structs structs fn-names
                                                    (conj path i j)
                                                    dd))
                                d
                                (range 1 (count clause)))))
                    d1
                    (range 2 (count stmt))))

          diags)))))


(defn- struct-type-deps
  "Direct struct-name dependencies of a struct's fields."
  [fields structs]
  (reduce (fn [acc f]
            (let [t (nth f 1)]
              (reduce (fn [a r] (if (contains? structs r) (conj a r) a))
                      acc
                      (collect-type-refs t #{}))))
          #{}
          fields))


(defn- find-cyclic-structs
  "Single O(V+E) 3-color DFS returning the set of struct names participating in
   or leading into a cycle."
  [structs]
  (letfn [(dfs
            [s state cyclic]
            (case (get state s)
              :done [state cyclic false]
              :visiting [state (conj cyclic s) true]
              (let [state1 (assoc state s :visiting)
                    [state2 cyclic2 hit?]
                    (reduce (fn [[st cyc h] dep]
                              (let [[st' cyc' dh] (dfs dep st cyc)]
                                [st' (if dh (conj cyc' s) cyc') (or h dh)]))
                            [state1 cyclic false]
                            (sort-by name (struct-type-deps (get structs s) structs)))]
                [(assoc state2 s :done) cyclic2 hit?])))]
    (second
      (reduce (fn [[st cyc] s]
                (let [[st' cyc' _] (dfs s st cyc)]
                  [st' cyc']))
              [{} #{}]
              (sort-by name (keys structs))))))


(defn- non-host-shareable-type-memo
  "Returns `[non-host-shareable? memo']` in O(V+E) across the struct graph."
  [t structs memo visiting]
  (cond
    (or (bool-type? t) (handle-type? t)) [true memo]

    (and (vector? t) (= :array (first t)) (>= (count t) 2))
    (non-host-shareable-type-memo (nth t 1) structs memo visiting)

    (and (keyword? t) (contains? structs t))
    (cond
      (contains? memo t) [(get memo t) memo]
      (contains? visiting t) [false memo]
      :else
      (let [visiting' (conj visiting t)
            [bad? memo']
            (reduce (fn [[b m] f]
                      (let [[fb m'] (non-host-shareable-type-memo (nth f 1) structs m visiting')]
                        [(or b fb) m']))
                    [false memo]
                    (get structs t))]
        [bad? (assoc memo' t bad?)]))

    :else [false memo]))


(defn- decompose-return
  "Split a non-void `:fn` return descriptor into `[ret-type ret-attrs]` where
   `ret-attrs` is the attribute map (if `ret` is `[type attr-map]`) or `nil`."
  [ret]
  (if (return-with-attr? ret)
    [(first ret) (second ret)]
    [ret nil]))


(defn- struct-interface-memo
  "Returns `[{:locs #{...} :dup-locs #{...} :builtins #{...} :dup-builtins #{...}} memo']`
   memoized per struct across the struct graph."
  [sname structs memo visiting]
  (let [empty-summary {:locs #{} :dup-locs #{} :builtins #{} :dup-builtins #{}}]
    (cond
      (not (contains? structs sname))
      [empty-summary memo]

      (contains? memo sname)
      [(get memo sname) memo]

      (contains? visiting sname)
      [empty-summary memo]

      :else
      (let [visiting' (conj visiting sname)
            [summary memo']
            (reduce
              (fn [[{:keys [locs dup-locs builtins dup-builtins]} m] f]
                (let [fattr (when (= 3 (count f)) (nth f 2))
                      loc (when (map? fattr) (:location fattr))
                      bi (when (map? fattr) (:builtin fattr))
                      locs1 (if (exact-int? loc) (conj locs loc) locs)
                      dups1 (if (and (exact-int? loc) (contains? locs loc))
                              (conj dup-locs loc)
                              dup-locs)
                      bis1 (if (keyword? bi) (conj builtins bi) builtins)
                      dup-bis1 (if (and (keyword? bi) (contains? builtins bi))
                                 (conj dup-builtins bi)
                                 dup-builtins)
                      ftype (nth f 1)]
                  (if (and (keyword? ftype) (contains? structs ftype))
                    (let [[child m'] (struct-interface-memo ftype structs m visiting')
                          loc-overlap (filter #(contains? locs1 %) (:locs child))
                          bi-overlap (filter #(contains? bis1 %) (:builtins child))]
                      [{:locs (into locs1 (:locs child))
                        :dup-locs (into (into dups1 (:dup-locs child)) loc-overlap)
                        :builtins (into bis1 (:builtins child))
                        :dup-builtins (into (into dup-bis1 (:dup-builtins child)) bi-overlap)}
                       m'])
                    [{:locs locs1 :dup-locs dups1 :builtins bis1 :dup-builtins dup-bis1} m])))
              [empty-summary memo]
              (get structs sname))]
        [summary (assoc memo' sname summary)]))))


(defn- validate-stage-builtins
  "Check that every builtin in `bis` is permitted for `stage` and `direction`
   (`:input` or `:output`)."
  [bis stage direction path diags]
  (let [allowed (if (= direction :input)
                  (get stage-input-builtins stage #{})
                  (get stage-output-builtins stage #{}))]
    (reduce (fn [ds b]
              (if (contains? allowed b)
                ds
                (conj ds (diag :yang.wgsl/invalid-attribute path
                               (str "@builtin(" (name b) ") is not valid as a :"
                                    (name stage) " " (name direction))))))
            diags
            (sort-by name bis))))


(defn- validate-module-cross
  [decls diags]
  (let [[d1 _ _ structs fn-names]
        (reduce
          (fn [[ds seen-names seen-bindings structs-map fns-set] i]
            (let [decl (nth decls i)
                  path [:decls i]
                  tag (first decl)
                  dname (decl-name decl)
                  ds1 (if (and (keyword? dname) (contains? seen-names dname))
                        (conj ds (diag :yang.wgsl/duplicate-name path
                                       (str "Duplicate top-level declaration name: :" (name dname))))
                        ds)
                  seen-names' (if (keyword? dname) (conj seen-names dname) seen-names)
                  structs-map' (if (and (= tag :struct) (keyword? dname) (vector? (nth decl 2)))
                                 (assoc structs-map dname (nth decl 2))
                                 structs-map)
                  fns-set' (if (and (= tag :fn) (keyword? dname))
                             (conj fns-set dname)
                             fns-set)
                  [ds2 seen-bindings']
                  (if (= tag :var)
                    (let [opts (nth decl 1)
                          gb [(:group opts) (:binding opts)]]
                      (if (contains? seen-bindings gb)
                        [(conj ds1 (diag :yang.wgsl/duplicate-binding (conj path 1)
                                         (str "Duplicate @group(" (first gb) ") @binding("
                                              (second gb) ") binding")))
                         seen-bindings]
                        [ds1 (conj seen-bindings gb)]))
                    [ds1 seen-bindings])]
              [ds2 seen-names' seen-bindings' structs-map' fns-set']))
          [diags #{} #{} {} #{}]
          (range (count decls)))
        cyclic-structs (find-cyclic-structs structs)
        rt-structs (into #{}
                         (keep (fn [[sname fields]]
                                 (when (struct-has-runtime-array? fields)
                                   sname)))
                         structs)
        bound-rt-structs (into #{}
                               (keep (fn [decl]
                                       (when (and (= :var (first decl))
                                                  (= :storage (:space (nth decl 1)))
                                                  (contains? rt-structs (nth decl 3)))
                                         (nth decl 3))))
                               decls)
        ;; Thread immutable memo tables across all declarations (linear O(V+E))
        [d2 _ _]
        (reduce
          (fn [[ds hs-memo if-memo] i]
            (let [decl (nth decls i)
                  path [:decls i]]
              (case (first decl)
                :var
                (let [sp (:space (nth decl 1))
                      vtype (nth decl 3)
                      ds0 (check-type-resolved vtype structs (conj path 3) ds)
                      [bad-hs? hs-memo']
                      (if (contains? #{:uniform :storage} sp)
                        (non-host-shareable-type-memo vtype structs hs-memo #{})
                        [false hs-memo])
                      ds1 (if bad-hs?
                            (conj ds0 (diag :yang.wgsl/non-host-shareable-type (conj path 3)
                                            "Host-shareable uniform/storage buffer cannot contain :bool or boolean vectors"))
                            ds0)
                      ds2 (if (and (= sp :uniform) (type-uses-struct-set? vtype rt-structs))
                            (conj ds1 (diag :yang.wgsl/invalid-runtime-array (conj path 3)
                                            "Uniform buffer cannot contain a runtime-sized array struct"))
                            ds1)
                      ds3 (if (and (= sp :storage)
                                   (vector? vtype)
                                   (= :array (first vtype))
                                   (type-uses-struct-set? (nth vtype 1) rt-structs))
                            (conj ds2 (diag :yang.wgsl/invalid-runtime-array (conj path 3)
                                            "Cannot nest a runtime-sized array struct inside an array"))
                            ds2)]
                  [ds3 hs-memo' if-memo])

                :struct
                (let [sname (nth decl 1)
                      fields (nth decl 2)
                      ds0 (if (contains? cyclic-structs sname)
                            (conj ds (diag :yang.wgsl/cyclic-struct path
                                           (str "Cyclic struct definition: :" (name sname))))
                            ds)
                      ds1 (if (and (contains? rt-structs sname)
                                   (not (contains? bound-rt-structs sname)))
                            (conj ds0 (diag :yang.wgsl/invalid-runtime-array path
                                            (str "Struct :" (name sname)
                                                 " contains a runtime-sized array and must be bound directly to a var<storage>")))
                            ds0)
                      ds2 (reduce
                            (fn [dds fi]
                              (let [f (nth fields fi)
                                    ftype (nth f 1)
                                    fattr (when (= 3 (count f)) (nth f 2))
                                    dds0 (check-type-resolved ftype structs (conj path 2 fi 1) dds)
                                    dds1 (if (type-uses-struct-set? ftype rt-structs)
                                           (conj dds0 (diag :yang.wgsl/invalid-runtime-array (conj path 2 fi 1)
                                                            "Struct field cannot hold a struct with a runtime-sized array"))
                                           dds0)
                                    dds2 (if (and (map? fattr) (contains? fattr :location) (bool-type? ftype))
                                           (conj dds1 (diag :yang.wgsl/non-host-shareable-type (conj path 2 fi 1)
                                                            "Inter-stage @location field cannot have boolean type"))
                                           dds1)]
                                dds2))
                            ds1
                            (range (count fields)))]
                  [ds2 hs-memo if-memo])

                :const
                (let [d-type (if (= 4 (count decl))
                               (let [t (nth decl 2)
                                     a (check-type-resolved t structs (conj path 2) ds)]
                                 (if (type-uses-struct-set? t rt-structs)
                                   (conj a (diag :yang.wgsl/invalid-runtime-array (conj path 2)
                                                 "Constant cannot hold a struct with a runtime-sized array"))
                                   a))
                               ds)
                      expr-idx (dec (count decl))
                      d-expr (check-expr-cross (nth decl expr-idx) rt-structs structs
                                               (conj path expr-idx) d-type)]
                  [d-expr hs-memo if-memo])

                :fn
                (let [{:keys [params ret opts body]} (parse-norm-fn-parts decl)
                      stage (:stage opts)
                      [ds1 _ _ if-memo1]
                      (reduce
                        (fn [[dds seen-locs seen-bis im] pi]
                          (let [p (nth params pi)
                                ptype (nth p 1)
                                pattr (when (= 3 (count p)) (nth p 2))
                                p-is-struct? (and (keyword? ptype) (contains? structs ptype))
                                dds0 (check-type-resolved ptype structs (conj path 2 pi 1) dds)
                                dds1 (if (type-uses-struct-set? ptype rt-structs)
                                       (conj dds0 (diag :yang.wgsl/invalid-runtime-array (conj path 2 pi 1)
                                                        "Function parameter cannot hold a struct with a runtime-sized array"))
                                       dds0)
                                dds2 (if (and (map? pattr) (contains? pattr :location) (bool-type? ptype))
                                       (conj dds1 (diag :yang.wgsl/non-host-shareable-type (conj path 2 pi 1)
                                                        "Entry-point @location parameter cannot have boolean type"))
                                       dds1)
                                dds2b (if (and p-is-struct? (map? pattr) (seq pattr))
                                        (conj dds2 (diag :yang.wgsl/invalid-attribute (conj path 2 pi 2)
                                                         "Cannot attach outer parameter attributes to a struct parameter; annotate struct fields instead"))
                                        dds2)
                                [p-locs p-dup-locs p-bis p-dup-bis im']
                                (if stage
                                  (cond
                                    p-is-struct?
                                    (let [[summary im2] (struct-interface-memo ptype structs im #{})]
                                      [(:locs summary) (:dup-locs summary)
                                       (:builtins summary) (:dup-builtins summary) im2])
                                    (and (map? pattr) (exact-int? (:location pattr)))
                                    [#{(:location pattr)} #{} #{} #{} im]
                                    (and (map? pattr) (keyword? (:builtin pattr)))
                                    [#{} #{} #{(:builtin pattr)} #{} im]
                                    :else [#{} #{} #{} #{} im])
                                  [#{} #{} #{} #{} im])
                                dds3 (if (and (= stage :compute) (seq p-locs))
                                       (conj dds2b (diag :yang.wgsl/invalid-attribute (conj path 2 pi)
                                                         "@location inputs are not valid on :compute entry points"))
                                       dds2b)
                                dds4 (if stage
                                       (validate-stage-builtins p-bis stage :input (conj path 2 pi) dds3)
                                       dds3)
                                dds5 (reduce (fn [acc-d loc]
                                               (conj acc-d
                                                     (diag :yang.wgsl/duplicate-location
                                                           (conj path 2 pi)
                                                           (str "Duplicate @location(" loc
                                                                ") in entry-point input interface"))))
                                             dds4
                                             (sort p-dup-locs))
                                dds6 (reduce (fn [acc-d bi]
                                               (conj acc-d
                                                     (diag :yang.wgsl/duplicate-builtin
                                                           (conj path 2 pi)
                                                           (str "Duplicate @builtin(" (name bi)
                                                                ") in entry-point input interface"))))
                                             dds5
                                             (sort-by name p-dup-bis))
                                [dds7 seen-locs']
                                (reduce (fn [[acc-d sl] loc]
                                          (if (contains? sl loc)
                                            [(conj acc-d
                                                   (diag :yang.wgsl/duplicate-location
                                                         (conj path 2 pi)
                                                         (str "Duplicate @location(" loc
                                                              ") in entry-point input interface")))
                                             sl]
                                            [acc-d (conj sl loc)]))
                                        [dds6 seen-locs]
                                        (sort p-locs))
                                [dds8 seen-bis']
                                (reduce (fn [[acc-d sb] bi]
                                          (if (contains? sb bi)
                                            [(conj acc-d
                                                   (diag :yang.wgsl/duplicate-builtin
                                                         (conj path 2 pi)
                                                         (str "Duplicate @builtin(" (name bi)
                                                              ") in entry-point input interface")))
                                             sb]
                                            [acc-d (conj sb bi)]))
                                        [dds7 seen-bis]
                                        (sort-by name p-bis))]
                            [dds8 seen-locs' seen-bis' im']))
                        [ds #{} #{} if-memo]
                        (range (count params)))
                      [ret-type ret-attrs] (if (void-return? ret) [nil nil] (decompose-return ret))
                      ret-is-struct? (and (keyword? ret-type) (contains? structs ret-type))
                      ds2 (if (void-return? ret)
                            ds1
                            (let [a (check-type-resolved ret structs (conj path 3) ds1)]
                              (if (type-uses-struct-set? ret rt-structs)
                                (conj a (diag :yang.wgsl/invalid-runtime-array (conj path 3)
                                              "Function return type cannot hold a struct with a runtime-sized array"))
                                a)))
                      ds3 (if (and (map? ret-attrs)
                                   (contains? ret-attrs :location)
                                   (bool-type? ret-type))
                            (conj ds2 (diag :yang.wgsl/non-host-shareable-type (conj path 3 0)
                                            "Entry-point @location return cannot have boolean type"))
                            ds2)
                      ds3b (if (and ret-is-struct? (map? ret-attrs) (seq ret-attrs))
                             (conj ds3 (diag :yang.wgsl/invalid-attribute (conj path 3 1)
                                             "Cannot attach outer return attributes to a struct return type; annotate struct fields instead"))
                             ds3)
                      [ds4 if-memo2]
                      (if (and stage (not (void-return? ret)))
                        (cond
                          ret-is-struct?
                          (let [[summary im2] (struct-interface-memo ret-type structs if-memo1 #{})
                                d-comp (if (and (= stage :compute) (seq (:locs summary)))
                                         (conj ds3b (diag :yang.wgsl/invalid-attribute (conj path 3)
                                                          "@location outputs are not valid on :compute entry points"))
                                         ds3b)
                                d-dups (reduce (fn [acc-d loc]
                                                 (conj acc-d
                                                       (diag :yang.wgsl/duplicate-location
                                                             (conj path 3)
                                                             (str "Duplicate @location(" loc
                                                                  ") in entry-point output interface"))))
                                               d-comp
                                               (sort (:dup-locs summary)))
                                d-dup-bis (reduce (fn [acc-d bi]
                                                    (conj acc-d
                                                          (diag :yang.wgsl/duplicate-builtin
                                                                (conj path 3)
                                                                (str "Duplicate @builtin(" (name bi)
                                                                     ") in entry-point output interface"))))
                                                  d-dups
                                                  (sort-by name (:dup-builtins summary)))]
                            [(validate-stage-builtins (:builtins summary) stage :output (conj path 3) d-dup-bis)
                             im2])

                          (and (map? ret-attrs) (keyword? (:builtin ret-attrs)))
                          [(validate-stage-builtins #{(:builtin ret-attrs)} stage :output (conj path 3 1) ds3b)
                           if-memo1]

                          (and (= stage :compute) (map? ret-attrs) (exact-int? (:location ret-attrs)))
                          [(conj ds3b (diag :yang.wgsl/invalid-attribute (conj path 3 1)
                                            "@location outputs are not valid on :compute entry points"))
                           if-memo1]

                          :else [ds3b if-memo1])
                        [ds3b if-memo1])
                      ds5 (reduce (fn [dds si]
                                    (check-stmt-cross (nth body si)
                                                      rt-structs structs fn-names
                                                      (conj path :body si)
                                                      dds))
                                  ds4
                                  (range (count body)))]
                  [ds5 hs-memo if-memo2])

                [ds hs-memo if-memo])))
          [d1 {} {}]
          (range (count decls)))]
    d2))


;; =============================================================================
;; Pass 4: Host-Independent Canonical Formatting
;; =============================================================================

(defn- format-type
  [t]
  (cond
    (keyword? t)
    (cond
      (contains? v1-scalar-types t) (get v1-scalar-types t)
      (contains? v1-vec-shorthands t) (format-type (get v1-vec-shorthands t))
      (contains? v1-mat-shorthands t) (format-type (get v1-mat-shorthands t))
      (= t :sampler) "sampler"
      (= t :texture-depth-2d) "texture_depth_2d"
      :else (name t))

    (vector? t)
    (let [tag (first t)]
      (cond
        (contains? v1-vec-tags tag)
        (str (name tag) "<" (format-type (nth t 1)) ">")

        (= tag :vec)
        (str "vec" (nth t 2) "<" (format-type (nth t 1)) ">")

        (contains? v1-mat-tags tag)
        (str (get v1-mat-tags tag) "<" (format-type (nth t 1)) ">")

        (= tag :array)
        (if (= 2 (count t))
          (str "array<" (format-type (nth t 1)) ">")
          (str "array<" (format-type (nth t 1)) ", " (nth t 2) ">"))

        (= tag :texture-2d)
        (str "texture_2d<" (format-type (nth t 1)) ">")

        (= tag :texture-storage-2d)
        (str "texture_storage_2d<" (name (nth t 1)) ", "
             (get v1-storage-texture-access (nth t 2)) ">")

        :else (name tag)))

    :else ""))


(defn- format-attr-prefix
  [attr-map]
  (if (and (map? attr-map) (seq attr-map))
    (cond
      (contains? attr-map :builtin)
      (str "@builtin(" (name (:builtin attr-map)) ") ")
      (contains? attr-map :location)
      (str "@location(" (:location attr-map) ") ")
      :else "")
    ""))


;; Tree-preserving minimal parenthesization respecting WGSL's strict grammar
;; (bitwise & | ^ and logical && || do not mix unparenthesized, shift requires
;; unary/primary operands, comparisons are non-associative, right-nested
;; equal-precedence arithmetic preserves explicit parens so float evaluation
;; order is never reassociated, and call arguments containing unparenthesized
;; `<`, `<=`, `>`, `>=`, `<<`, `>>` are parenthesized to prevent W3C WGSL
;; template-list discovery across comma-separated argument boundaries).

(defn- expand-nary
  "Left-fold n-ary :+, :*, :&&, :|| into binary trees before formatting."
  [expr]
  (if (and (vector? expr)
           (contains? v1-nary-ops (first expr))
           (> (count expr) 3))
    (let [op (first expr)]
      (reduce (fn [acc x] [op acc x])
              [op (nth expr 1) (nth expr 2)]
              (subvec expr 3)))
    expr))


(defn- negative-literal?
  [expr]
  (cond
    (number? expr) (or (neg? (to-double expr)) (neg-zero? expr))
    (and (vector? expr) (= :i32 (first expr)))
    (and (neg? (nth expr 1)) (not= i32-min (nth expr 1)))
    (and (vector? expr) (= :f32 (first expr)))
    (let [r (f32-round (nth expr 1))]
      (or (neg? r) (neg-zero? r)))
    (and (vector? expr) (= :f32-lit (first expr)))
    (str/starts-with? (nth expr 1) "-")
    :else false))


(defn- expr-kind
  "Classify a binary-normalized expression for WGSL precedence rules."
  [expr]
  (cond
    (or (boolean? expr) (keyword? expr)) :atom
    (number? expr) (if (negative-literal? expr) :unary :atom)
    (vector? expr)
    (let [tag (first expr)]
      (cond
        (contains? #{:i32 :u32 :f32 :f32-lit} tag)
        (if (negative-literal? expr) :unary :atom)
        (contains? #{:. :nth :call} tag) :postfix
        (contains? v1-unary-ops tag) :unary
        (contains? #{:* :/ :%} tag) :mul
        (contains? #{:+ :-} tag) :add
        (contains? #{:shl :shr} tag) :shift
        (= tag :bit-and) :bit-and
        (= tag :bit-xor) :bit-xor
        (= tag :bit-or) :bit-or
        (contains? #{:== :!= :< :<= :> :>=} tag) :cmp
        (= tag :&&) :and
        (= tag :||) :or
        :else :atom))
    :else :atom))


(defn- needs-parens?
  "Return true iff `child` must be parenthesized as the `side` (:left, :right,
   :unary, :postfix) operand of `parent-kind`."
  [parent-kind side child-kind]
  (case side
    :postfix
    (not (contains? #{:atom :postfix} child-kind))

    :unary
    (not (contains? #{:atom :postfix} child-kind))

    :left
    (case parent-kind
      :mul (not (contains? #{:atom :postfix :unary :mul} child-kind))
      :add (not (contains? #{:atom :postfix :unary :mul :add} child-kind))
      :shift (not (contains? #{:atom :postfix :unary} child-kind))
      :bit-and (not (contains? #{:atom :postfix :unary :bit-and} child-kind))
      :bit-xor (not (contains? #{:atom :postfix :unary :bit-xor} child-kind))
      :bit-or (not (contains? #{:atom :postfix :unary :bit-or} child-kind))
      :cmp (not (contains? #{:atom :postfix :unary :mul :add} child-kind))
      :and (not (contains? #{:atom :postfix :unary :mul :add :cmp :and} child-kind))
      :or (not (contains? #{:atom :postfix :unary :mul :add :cmp :or} child-kind))
      true)

    :right
    (case parent-kind
      ;; Right-nested equal-precedence arithmetic MUST keep parens to preserve
      ;; floating-point evaluation order: a + (b + c), a * (b * c)
      :mul (not (contains? #{:atom :postfix :unary} child-kind))
      :add (not (contains? #{:atom :postfix :unary :mul} child-kind))
      :shift (not (contains? #{:atom :postfix :unary} child-kind))
      ;; Bitwise right-nested also keeps parens to preserve exact tree
      :bit-and (not (contains? #{:atom :postfix :unary} child-kind))
      :bit-xor (not (contains? #{:atom :postfix :unary} child-kind))
      :bit-or (not (contains? #{:atom :postfix :unary} child-kind))
      :cmp (not (contains? #{:atom :postfix :unary :mul :add} child-kind))
      :and (not (contains? #{:atom :postfix :unary :mul :add :cmp} child-kind))
      :or (not (contains? #{:atom :postfix :unary :mul :add :cmp} child-kind))
      true)))


(defn- has-top-level-angle-op?
  "True if `expr` contains a comparison (`<`, `<=`, `>`, `>=`) or shift
   (`<<`, `>>`) operator that would appear outside parentheses at the top level
   of a call argument (preventing W3C WGSL template-list discovery ambiguity
   across comma-separated arguments such as `vec2(a < b, a > b)`)."
  [raw-expr]
  (let [expr (expand-nary raw-expr)]
    (if-not (vector? expr)
      false
      (let [tag (first expr)]
        (cond
          (contains? template-angle-ops tag) true
          (contains? #{:call :nth :. :i32 :u32 :f32 :f32-lit} tag) false
          (contains? v1-unary-ops tag)
          (let [child (expand-nary (nth expr 1))]
            (and (not (needs-parens? :unary :unary (expr-kind child)))
                 (has-top-level-angle-op? child)))
          (contains? v1-binary-ops tag)
          (let [pk (expr-kind expr)
                l (expand-nary (nth expr 1))
                r (expand-nary (nth expr 2))]
            (or (and (not (needs-parens? pk :left (expr-kind l)))
                     (has-top-level-angle-op? l))
                (and (not (needs-parens? pk :right (expr-kind r)))
                     (has-top-level-angle-op? r))))
          :else false)))))


(declare format-expr)


(defn- format-child
  [parent-kind side child]
  (let [c (expand-nary child)
        ck (expr-kind c)
        s (format-expr c)]
    (if (needs-parens? parent-kind side ck)
      (str "(" s ")")
      s)))


(defn- format-call-arg
  [arg]
  (let [s (format-expr arg)]
    (if (has-top-level-angle-op? arg)
      (str "(" s ")")
      s)))


(defn- format-call-target
  [target]
  (cond
    (keyword? target)
    (cond
      (contains? v1-componentless-vecs target) (name target)
      (or (contains? v1-scalar-types target)
          (contains? v1-vec-shorthands target)
          (contains? v1-mat-shorthands target))
      (format-type target)
      :else (name target))

    (vector? target)
    (format-type target)

    :else ""))


(defn- format-expr
  [raw-expr]
  (let [expr (expand-nary raw-expr)]
    (cond
      (boolean? expr) (if expr "true" "false")
      (number? expr) (format-double expr)
      (keyword? expr) (name expr)
      (vector? expr)
      (let [tag (first expr)]
        (cond
          (= tag :i32)
          (let [n (nth expr 1)]
            ;; W3C WGSL: -2147483648i overflows i32 literal; AbstractInt cast is valid WGSL
            (if (= n i32-min)
              "i32(-2147483648)"
              (str n "i")))

          (= tag :u32)
          (str (nth expr 1) "u")

          (= tag :f32)
          (str (format-double (f32-round (nth expr 1))) "f")

          (= tag :f32-lit)
          (nth expr 1)

          (contains? v1-unary-ops tag)
          (str (get v1-unary-ops tag)
               (format-child :unary :unary (nth expr 1)))

          (contains? v1-binary-ops tag)
          (let [pk (expr-kind expr)]
            (str (format-child pk :left (nth expr 1))
                 " " (get v1-binary-ops tag) " "
                 (format-child pk :right (nth expr 2))))

          (= tag :.)
          (str (format-child :postfix :postfix (nth expr 1))
               "." (name (nth expr 2)))

          (= tag :nth)
          (str (format-child :postfix :postfix (nth expr 1))
               "[" (format-expr (nth expr 2)) "]")

          (= tag :call)
          (str (format-call-target (nth expr 1))
               "("
               (str/join ", " (map format-call-arg (subvec expr 2)))
               ")")

          :else ""))
      :else "")))


(defn- indent-str
  [level]
  (apply str (repeat (* 4 level) " ")))


(defn- format-simple-stmt
  "Format a statement without leading indent or trailing semicolon/newline
   (shared between standalone statements and `for` header init/step)."
  [stmt]
  (let [tag (first stmt)]
    (cond
      (= tag :let)
      (if (= 3 (count stmt))
        (str "let " (name (nth stmt 1)) " = " (format-expr (nth stmt 2)))
        (str "let " (name (nth stmt 1)) ": " (format-type (nth stmt 2))
             " = " (format-expr (nth stmt 3))))

      (= tag :var)
      (if (= 3 (count stmt))
        (str "var " (name (nth stmt 1)) " = " (format-expr (nth stmt 2)))
        (str "var " (name (nth stmt 1)) ": " (format-type (nth stmt 2))
             " = " (format-expr (nth stmt 3))))

      (= tag :var-decl)
      (str "var " (name (nth stmt 1)) ": " (format-type (nth stmt 2)))

      (= tag :set!)
      (str (format-expr (nth stmt 1)) " = " (format-expr (nth stmt 2)))

      (contains? v1-compound-assign-ops tag)
      (str (format-expr (nth stmt 1)) " " (get v1-compound-assign-ops tag) " "
           (format-expr (nth stmt 2)))

      (contains? v1-inc-dec-ops tag)
      (str (format-expr (nth stmt 1)) (get v1-inc-dec-ops tag))

      (= tag :expr)
      (format-expr (nth stmt 1))

      :else "")))


(declare format-stmts format-if-tail)


(defn- format-if-tail
  "Format `if (test) { ... }` (and any `else if` / `else` chain), without
   leading indent on the initial `if`."
  [stmt level]
  (let [ind (indent-str level)
        test-s (format-expr (nth stmt 1))
        then-body (format-stmts (nth stmt 2) (inc level))
        head (str "if (" test-s ") {\n" then-body ind "}")]
    (if (= 3 (count stmt))
      (str head "\n")
      (let [else-s (nth stmt 3)]
        (cond
          (nil? else-s) (str head "\n")
          (and (vector? else-s) (= :if (first else-s)))
          (str head " else " (format-if-tail else-s level))
          (and (vector? else-s) (= 1 (count else-s))
               (vector? (first else-s)) (= :if (first (first else-s))))
          (str head " else " (format-if-tail (first else-s) level))
          :else
          (str head " else {\n" (format-stmts else-s (inc level)) ind "}\n"))))))


(defn- format-switch-selector
  [sel]
  (cond
    (= sel :default) "default"
    (keyword? sel) (name sel)
    :else (format-expr sel)))


(defn- format-stmt
  [stmt level]
  (let [ind (indent-str level)
        tag (first stmt)]
    (cond
      (contains? for-init-tags tag)
      (str ind (format-simple-stmt stmt) ";\n")

      (= tag :break) (str ind "break;\n")
      (= tag :continue) (str ind "continue;\n")
      (= tag :discard) (str ind "discard;\n")

      (= tag :return)
      (if (= 1 (count stmt))
        (str ind "return;\n")
        (str ind "return " (format-expr (nth stmt 1)) ";\n"))

      (= tag :if)
      (str ind (format-if-tail stmt level))

      (= tag :for)
      (let [init-s (if (some? (nth stmt 1)) (format-simple-stmt (nth stmt 1)) "")
            cond-s (if (some? (nth stmt 2)) (format-expr (nth stmt 2)) "")
            step-s (if (some? (nth stmt 3)) (format-simple-stmt (nth stmt 3)) "")
            body-s (format-stmts (subvec stmt 4) (inc level))]
        (str ind "for (" init-s "; " cond-s "; " step-s ") {\n"
             body-s
             ind "}\n"))

      (= tag :while)
      (str ind "while (" (format-expr (nth stmt 1)) ") {\n"
           (format-stmts (subvec stmt 2) (inc level))
           ind "}\n")

      (= tag :switch)
      (let [clauses-s
            (apply str
                   (map (fn [clause]
                          (let [sel (first clause)
                                cind (indent-str (inc level))
                                header (cond
                                         (= sel :default) "default:"
                                         (and (vector? sel) (not (contains? #{:i32 :u32} (first sel))))
                                         (str "case " (str/join ", " (map format-switch-selector sel)) ":")
                                         :else
                                         (str "case " (format-switch-selector sel) ":"))]
                            (str cind header " {\n"
                                 (format-stmts (subvec clause 1) (+ level 2))
                                 cind "}\n")))
                        (subvec stmt 2)))]
        (str ind "switch (" (format-expr (nth stmt 1)) ") {\n"
             clauses-s
             ind "}\n"))

      :else "")))


(defn- format-stmts
  [stmts level]
  (apply str (map #(format-stmt % level) stmts)))


(defn- format-decl
  [decl]
  (case (first decl)
    :const
    (if (= 3 (count decl))
      (str "const " (name (nth decl 1)) " = " (format-expr (nth decl 2)) ";\n")
      (str "const " (name (nth decl 1)) ": " (format-type (nth decl 2))
           " = " (format-expr (nth decl 3)) ";\n"))

    :struct
    (let [sname (name (nth decl 1))
          fields (nth decl 2)
          fields-s (apply str
                          (map (fn [f]
                                 (let [fattr (when (= 3 (count f)) (nth f 2))]
                                   (str "    "
                                        (format-attr-prefix fattr)
                                        (name (nth f 0)) ": " (format-type (nth f 1)) ",\n")))
                               fields))]
      (str "struct " sname " {\n" fields-s "}\n"))

    :var
    (let [opts (nth decl 1)
          g (:group opts)
          b (:binding opts)
          sp (:space opts)
          acc (:access opts)
          space-s (case sp
                    :uniform "<uniform>"
                    :storage (if acc
                               (str "<storage, " (get v1-storage-var-access acc) ">")
                               "<storage>")
                    "")]
      (str "@group(" g ") @binding(" b ") var" space-s " "
           (name (nth decl 2)) ": " (format-type (nth decl 3)) ";\n"))

    :fn
    (let [{:keys [fn-name params ret opts body]} (parse-norm-fn-parts decl)
          stage (:stage opts)
          ws (:workgroup-size opts)
          stage-prefix (case stage
                         :vertex "@vertex "
                         :fragment "@fragment "
                         :compute (str "@compute @workgroup_size("
                                       (nth ws 0) ", " (nth ws 1) ", " (nth ws 2) ") ")
                         "")
          params-s (str/join ", "
                             (map (fn [p]
                                    (let [pattr (when (= 3 (count p)) (nth p 2))]
                                      (str (format-attr-prefix pattr)
                                           (name (nth p 0))
                                           ": " (format-type (nth p 1)))))
                                  params))
          ret-s (cond
                  (void-return? ret) ""
                  (return-with-attr? ret)
                  (str " -> " (format-attr-prefix (second ret)) (format-type (first ret)))
                  :else
                  (str " -> " (format-type ret)))]
      (str stage-prefix "fn " (name fn-name) "(" params-s ")" ret-s " {\n"
           (format-stmts body 1)
           "}\n"))))


;; =============================================================================
;; Metadata Extraction
;; =============================================================================

(defn- extract-bindings
  [decls]
  (->> decls
       (keep (fn [decl]
               (when (= :var (first decl))
                 (let [opts (nth decl 1)]
                   (cond-> {:group (:group opts)
                            :binding (:binding opts)
                            :name (nth decl 2)
                            :type (nth decl 3)}
                     (:space opts) (assoc :space (:space opts))
                     (:access opts) (assoc :access (:access opts)))))))
       (sort-by (juxt :group :binding))
       vec))


(defn- extract-entry-points
  [decls]
  (->> decls
       (keep (fn [decl]
               (when (= :fn (first decl))
                 (let [{:keys [fn-name opts]} (parse-norm-fn-parts decl)]
                   (when-let [stage (:stage opts)]
                     (cond-> {:name fn-name :stage stage}
                       (:workgroup-size opts) (assoc :workgroup-size (:workgroup-size opts))))))))
       vec))


;; =============================================================================
;; Public API
;; =============================================================================

(defn emit
  "Compile a `[:wgsl/module & decls]` EDN module into deterministic canonical
   WGSL with SHA-256 `:content-hash`, extracted `:bindings`, and `:entry-points`.

   Optional `opts`: `{:library {helper-kw decl-edn}}` for dead-helper pruning
   and deterministic topological splicing.

   Total function: malformed EDN input always returns a structured `:error`
   map with `:diagnostics` and never throws an uncaught host exception."
  ([module-edn] (emit module-edn nil))
  ([module-edn opts]
   (try
     (if-not (and (vector? module-edn) (= :wgsl/module (first module-edn)))
       (error-result [(diag :yang.wgsl/unknown-form []
                            "Module must be a vector starting with :wgsl/module")])
       (let [;; Pass 1: Context-sensitive Hiccup flattening
             module-decls (mapv normalize-decl (flatten-items (subvec module-edn 1)))
             ;; Pass 2: Reachable library splicing (topological order, cycle detection)
             {:keys [decls diagnostics]} (validate-and-splice-library module-decls opts)]
         (if (seq diagnostics)
           (error-result diagnostics)
           ;; Pass 3: Static structural validation
           (let [local-diags (reduce (fn [ds i]
                                       (validate-decl-local (nth decls i) i ds))
                                     []
                                     (range (count decls)))]
             (if (seq local-diags)
               (error-result local-diags)
               (let [cross-diags (validate-module-cross decls [])]
                 (if (seq cross-diags)
                   (error-result cross-diags)
                   ;; Pass 4: Canonical deterministic formatting + SHA-256 digest
                   (let [wgsl (apply str (map format-decl decls))]
                     {:status :ok
                      :wgsl wgsl
                      :content-hash (content-hash wgsl)
                      :bindings (extract-bindings decls)
                      :entry-points (extract-entry-points decls)
                      :diagnostics []}))))))))
     (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
       (error-result [(diag :yang.wgsl/internal-error []
                            (str "Unexpected compiler error: " e))])))))
