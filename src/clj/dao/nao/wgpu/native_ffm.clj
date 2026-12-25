(ns dao.nao.wgpu.native-ffm
  "JVM Java FFM (`java.lang.foreign.*`) transport backend for `dao.nao.wgpu.native`.
   Resolves all FFM classes and methods dynamically so this namespace always loads
   cleanly on JDK 17, JDK 21 (without `--enable-preview`), and JDK 22+."
  (:require [dao.host.text :as text])
  (:import (java.io File)
           (java.lang.invoke MethodHandle MethodHandles)
           (java.lang.reflect Array)
           (java.nio.file Path)
           (java.util Optional)))


(def ^:private max-error-bytes 4096)
(def ^:private max-u32 0xffffffff)


(defn- check-bytes
  ^bytes [label data]
  (when-not (bytes? data)
    (throw (IllegalArgumentException.
             (str label " must be a byte array, got: " (type data)))))
  data)


(defn- check-capacity
  ^long [capacity]
  (when-not (integer? capacity)
    (throw (IllegalArgumentException.
             (str "poll capacity must be an integer, got: " (pr-str capacity)))))
  (let [cap (long capacity)]
    (when (or (neg? cap) (> cap Integer/MAX_VALUE))
      (throw (IllegalArgumentException.
               (str "poll capacity out of JVM byte-array range [0, " Integer/MAX_VALUE "]: " cap))))
    cap))


(defn- u32-bits
  [label value]
  (when-not (integer? value)
    (throw (IllegalArgumentException.
             (str label " must be an integer, got: " (pr-str value)))))
  (let [v (long value)]
    (when (or (neg? v) (> v max-u32))
      (throw (IllegalArgumentException.
               (str label " out of u32 range [0, " max-u32 "]: " v))))
    (unchecked-int v)))


(defn- unreflect
  [^Class cls ^String method-name param-classes]
  (let [m (.getMethod cls method-name (into-array Class param-classes))]
    (.unreflect (MethodHandles/publicLookup) m)))


(defn- resolve-ffm-api
  "Reflectively probe `java.lang.foreign.*` and return a map of MethodHandles and
   ValueLayout constants, or `nil` when FFM is unavailable on the current JVM."
  []
  (try
    (let [linker-cls (Class/forName "java.lang.foreign.Linker")
          lookup-cls (Class/forName "java.lang.foreign.SymbolLookup")
          arena-cls (Class/forName "java.lang.foreign.Arena")
          allocator-cls (Class/forName "java.lang.foreign.SegmentAllocator")
          descriptor-cls (Class/forName "java.lang.foreign.FunctionDescriptor")
          layout-cls (Class/forName "java.lang.foreign.MemoryLayout")
          value-layout-cls (Class/forName "java.lang.foreign.ValueLayout")
          of-byte-cls (Class/forName "java.lang.foreign.ValueLayout$OfByte")
          of-int-cls (Class/forName "java.lang.foreign.ValueLayout$OfInt")
          of-long-cls (Class/forName "java.lang.foreign.ValueLayout$OfLong")
          segment-cls (Class/forName "java.lang.foreign.MemorySegment")
          option-cls (Class/forName "java.lang.foreign.Linker$Option")
          empty-options (Array/newInstance option-cls 0)
          layout-array-cls (class (Array/newInstance layout-cls 0))
          ;; Calling nativeLinker() verifies preview/FFM is actually enabled at runtime.
          native-linker-m (.getMethod linker-cls "nativeLinker" (into-array Class []))
          linker (.invoke native-linker-m nil (object-array 0))
          global-arena (.invoke (.getMethod arena-cls "global" (into-array Class []))
                                nil (object-array 0))
          downcall-m (.getMethod linker-cls "downcallHandle"
                                 (into-array Class [segment-cls descriptor-cls (class empty-options)]))
          library-lookup-m (.getMethod lookup-cls "libraryLookup"
                                       (into-array Class [Path arena-cls]))
          find-m (.getMethod lookup-cls "find" (into-array Class [String]))
          of-m (.getMethod descriptor-cls "of" (into-array Class [layout-cls layout-array-cls]))]
      {:linker linker
       :global-arena global-arena
       :empty-options empty-options
       :layout-cls layout-cls
       :downcall-m downcall-m
       :library-lookup-m library-lookup-m
       :find-m find-m
       :of-m of-m
       :address (.get (.getField value-layout-cls "ADDRESS") nil)
       :java-byte (.get (.getField value-layout-cls "JAVA_BYTE") nil)
       :java-int (.get (.getField value-layout-cls "JAVA_INT") nil)
       :java-long (.get (.getField value-layout-cls "JAVA_LONG") nil)
       :null-segment (.get (.getField segment-cls "NULL") nil)
       :of-confined (unreflect arena-cls "ofConfined" [])
       :allocate (unreflect allocator-cls "allocate" [Long/TYPE Long/TYPE])
       :fill (unreflect segment-cls "fill" [Byte/TYPE])
       :copy-from-array (unreflect segment-cls "copy"
                                   [Object Integer/TYPE segment-cls value-layout-cls
                                    Long/TYPE Integer/TYPE])
       :as-slice (unreflect segment-cls "asSlice" [Long/TYPE Long/TYPE])
       :to-bytes (unreflect segment-cls "toArray" [of-byte-cls])
       :get-int (unreflect segment-cls "get" [of-int-cls Long/TYPE])
       :get-long (unreflect segment-cls "get" [of-long-cls Long/TYPE])})
    (catch Throwable _
      nil)))


(defn- make-descriptor
  [{:keys [layout-cls of-m]} ret-layout arg-layouts]
  (let [n (count arg-layouts)
        arr (Array/newInstance ^Class layout-cls n)]
    (dotimes [i n]
      (Array/set arr i (nth arg-layouts i)))
    (.invoke ^java.lang.reflect.Method of-m nil (object-array [ret-layout arr]))))


(defn- bind-symbol
  [{:keys [linker empty-options downcall-m find-m] :as api} lookup ^String sym-name ret-layout arg-layouts]
  (let [^Optional found (.invoke ^java.lang.reflect.Method find-m lookup (object-array [sym-name]))]
    (when-not (.isPresent found)
      (throw (ex-info "Missing native WGPU symbol" {:symbol sym-name})))
    (let [seg (.get found)
          desc (make-descriptor api ret-layout arg-layouts)]
      (.invoke ^java.lang.reflect.Method downcall-m linker
               (object-array [seg desc empty-options])))))


(defn- alloc-zeroed
  [{:keys [allocate fill]} arena ^long size ^long alignment]
  (let [seg (.invokeWithArguments ^MethodHandle allocate
                                  (object-array [arena (long (max size 1)) alignment]))]
    (.invokeWithArguments ^MethodHandle fill (object-array [seg (byte 0)]))
    seg))


(defn- copy-bytes-in
  [{:keys [copy-from-array java-byte] :as api} arena label data]
  (let [^bytes buf (check-bytes label data)
        n (alength buf)
        seg (alloc-zeroed api arena n 8)]
    (when (pos? n)
      (.invokeWithArguments ^MethodHandle copy-from-array
                            (object-array [buf (int 0) seg java-byte (long 0) n])))
    [seg (unchecked-int n)]))


(defn- read-bytes-out
  [{:keys [as-slice to-bytes java-byte]} seg ^long n]
  (if (zero? n)
    (byte-array 0)
    (let [slice (.invokeWithArguments ^MethodHandle as-slice
                                      (object-array [seg (long 0) n]))]
      (.invokeWithArguments ^MethodHandle to-bytes (object-array [slice java-byte])))))


(defn load-backend
  "Load the native WGPU library at `library-path` via Java FFM.
   Returns `nil` when FFM is unavailable on the current JVM or the library cannot
   be loaded; otherwise returns the 8-symbol `:ffm` transport map."
  [library-path]
  (when (and (string? library-path) (.isFile (File. ^String library-path)))
    (when-let [{:keys [global-arena library-lookup-m address java-int java-long
                       null-segment of-confined get-int get-long]
                :as api}
               (resolve-ffm-api)]
      (try
        (let [path (Path/of ^String library-path (into-array String []))
              lookup (.invoke ^java.lang.reflect.Method library-lookup-m nil
                              (object-array [path global-arena]))
              ^MethodHandle version-mh (bind-symbol api lookup "jolt_wgpu_abi_version"
                                                    java-int [])
              ^MethodHandle error-mh (bind-symbol api lookup "jolt_wgpu_last_error"
                                                  java-long [address java-int])
              ^MethodHandle open-mh (bind-symbol api lookup "jolt_wgpu_open"
                                                 java-long [address java-int address])
              ^MethodHandle close-mh (bind-symbol api lookup "jolt_wgpu_close"
                                                  java-long [java-long])
              ^MethodHandle attach-mh (bind-symbol api lookup "jolt_wgpu_attach_surface"
                                                   java-long [java-long address java-int])
              ^MethodHandle detach-mh (bind-symbol api lookup "jolt_wgpu_detach_surface"
                                                   java-long [java-long java-int])
              ^MethodHandle submit-mh (bind-symbol api lookup "jolt_wgpu_submit_batch"
                                                   java-long [java-long address java-int])
              ^MethodHandle poll-mh (bind-symbol api lookup "jolt_wgpu_poll_facts"
                                                 java-long [java-long address java-int address])
              new-arena (fn ^java.lang.AutoCloseable []
                          (.invokeWithArguments ^MethodHandle of-confined (object-array 0)))
              last-error (fn []
                           (let [n (long (.invokeWithArguments error-mh
                                                               (object-array [null-segment (int 0)])))]
                             (if (<= 0 n max-error-bytes)
                               (with-open [arena (new-arena)]
                                 (let [cap (inc n)
                                       buf (alloc-zeroed api arena cap 1)]
                                   (.invokeWithArguments error-mh
                                                         (object-array [buf (int cap)]))
                                   (text/utf8-decode (read-bytes-out api buf n))))
                               "Native diagnostic unavailable")))
              result (fn [^long rc]
                       (if (neg? rc)
                         {:rc rc :detail (last-error)}
                         {:rc rc}))]
          {:backend :ffm
           :abi-version (fn []
                          (Integer/toUnsignedLong
                            (int (.invokeWithArguments version-mh (object-array 0)))))
           :last-error last-error
           :open (fn [descriptor]
                   (with-open [arena (new-arena)]
                     (let [[desc-seg n] (copy-bytes-in api arena "open descriptor" descriptor)
                           out-seg (alloc-zeroed api arena 8 8)
                           rc (long (.invokeWithArguments open-mh
                                                          (object-array [desc-seg n out-seg])))]
                       (if (neg? rc)
                         {:rc rc :detail (last-error)}
                         {:rc rc
                          :context (long (.invokeWithArguments ^MethodHandle get-long
                                                               (object-array [out-seg java-long (long 0)])))}))))
           :close (fn [ctx]
                    (result (long (.invokeWithArguments close-mh (object-array [(long ctx)])))))
           :attach (fn [ctx data]
                     (with-open [arena (new-arena)]
                       (let [[buf n] (copy-bytes-in api arena "surface descriptor" data)]
                         (result (long (.invokeWithArguments attach-mh
                                                             (object-array [(long ctx) buf n])))))))
           :detach (fn [ctx slot]
                     (let [slot-u32 (u32-bits "surface slot" slot)]
                       (result (long (.invokeWithArguments detach-mh
                                                           (object-array [(long ctx) slot-u32]))))))
           :submit (fn [ctx data]
                     (with-open [arena (new-arena)]
                       (let [[buf n] (copy-bytes-in api arena "submit batch" data)]
                         (result (long (.invokeWithArguments submit-mh
                                                             (object-array [(long ctx) buf n])))))))
           :poll (fn [ctx capacity]
                   (let [cap (check-capacity capacity)]
                     (with-open [arena (new-arena)]
                       (let [out-seg (alloc-zeroed api arena cap 8)
                             written-seg (alloc-zeroed api arena 4 4)
                             rc (long (.invokeWithArguments poll-mh
                                                            (object-array [(long ctx) out-seg (unchecked-int cap) written-seg])))]
                         (if (neg? rc)
                           {:rc rc :detail (last-error)}
                           (let [written (Integer/toUnsignedLong
                                           (int (.invokeWithArguments ^MethodHandle get-int
                                                                      (object-array [written-seg java-int (long 0)]))))]
                             (when (> written cap)
                               (throw (ex-info "Native poll_facts wrote more bytes than capacity"
                                               {:written written :capacity cap})))
                             {:rc rc
                              :records-bytes (read-bytes-out api out-seg written)}))))))})
        (catch Throwable _
          nil)))))
