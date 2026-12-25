(ns dao.nao.wgpu.native-jna
  "JVM JNA transport for the 8-symbol native WGPU C ABI."
  (:require [dao.host.text :as text])
  (:import (com.sun.jna Function Memory NativeLibrary Pointer)
           (java.io File)))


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


(defn- with-buffer
  [^long n f]
  (let [m (Memory. (long (max n 1)))]
    (try
      (.clear m)
      (f m)
      (finally
        (.close m)))))


(defn- copy-in
  [label data f]
  (let [^bytes buf (check-bytes label data)
        n (alength buf)]
    (with-buffer n
      (fn [^Memory m]
        (when (pos? n)
          (.write m 0 buf 0 n))
        (f m (unchecked-int n))))))


(defn- read-bytes-out
  [^Memory m ^long n]
  (if (zero? n)
    (byte-array 0)
    (.getByteArray m 0 (int n))))


(defn load-backend
  "Load the native WGPU library at `library-path` via JNA and return the
   8-symbol transport map, or nil on failure."
  [library-path]
  (try
    (when (and (string? library-path) (.isFile (File. ^String library-path)))
      (let [lib (NativeLibrary/getInstance ^String library-path)
            ^Function f-version (.getFunction lib "jolt_wgpu_abi_version")
            ^Function f-error (.getFunction lib "jolt_wgpu_last_error")
            ^Function f-open (.getFunction lib "jolt_wgpu_open")
            ^Function f-close (.getFunction lib "jolt_wgpu_close")
            ^Function f-attach (.getFunction lib "jolt_wgpu_attach_surface")
            ^Function f-detach (.getFunction lib "jolt_wgpu_detach_surface")
            ^Function f-submit (.getFunction lib "jolt_wgpu_submit_batch")
            ^Function f-poll (.getFunction lib "jolt_wgpu_poll_facts")
            last-error-fn
            (fn []
              (let [n (.invokeLong f-error (object-array [Pointer/NULL (int 0)]))]
                (if (<= 0 n max-error-bytes)
                  (if (zero? n)
                    ""
                    (with-buffer (inc n)
                      (fn [^Memory m]
                        (.invokeLong f-error (object-array [m (unchecked-int (inc n))]))
                        (text/utf8-decode (read-bytes-out m n)))))
                  "Native diagnostic unavailable")))
            result-fn
            (fn [rc]
              (cond-> {:rc (long rc)}
                (neg? rc) (assoc :detail (last-error-fn))))]
        {:backend :jna
         :abi-version (fn []
                        (Integer/toUnsignedLong (.invokeInt f-version (object-array 0))))
         :last-error last-error-fn
         :open (fn [descriptor]
                 (with-buffer 8
                   (fn [^Memory out]
                     (let [rc (copy-in "open descriptor" descriptor
                                       (fn [^Memory p n]
                                         (.invokeLong f-open (object-array [p n out]))))]
                       (if (neg? rc)
                         (result-fn rc)
                         {:rc (long rc) :context (.getLong out 0)})))))
         :close (fn [ctx]
                  (result-fn (.invokeLong f-close (object-array [(long ctx)]))))
         :attach (fn [ctx data]
                   (copy-in "surface descriptor" data
                            (fn [^Memory p n]
                              (result-fn (.invokeLong f-attach (object-array [(long ctx) p n]))))))
         :detach (fn [ctx slot]
                   (let [slot-u32 (u32-bits "surface slot" slot)]
                     (result-fn (.invokeLong f-detach (object-array [(long ctx) slot-u32])))))
         :submit (fn [ctx data]
                   (copy-in "submit batch" data
                            (fn [^Memory p n]
                              (result-fn (.invokeLong f-submit (object-array [(long ctx) p n]))))))
         :poll (fn [ctx capacity]
                 (let [cap (check-capacity capacity)]
                   (with-buffer 4
                     (fn [^Memory written-mem]
                       (with-buffer cap
                         (fn [^Memory out]
                           (let [rc (.invokeLong f-poll
                                                 (object-array [(long ctx) out (unchecked-int cap) written-mem]))]
                             (if (neg? rc)
                               (result-fn rc)
                               (let [written (Integer/toUnsignedLong (.getInt written-mem 0))]
                                 (when (> written cap)
                                   (throw (ex-info "Native poll_facts wrote more bytes than capacity"
                                                   {:written written :capacity cap})))
                                 {:rc (long rc)
                                  :records-bytes (read-bytes-out out written)})))))))))}))
    (catch Throwable _
      nil)))
