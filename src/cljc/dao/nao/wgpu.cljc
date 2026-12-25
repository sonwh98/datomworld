(ns dao.nao.wgpu
  "Host-local GPU stream composition.

   Default :local/wgpu-facts admission is evict-oldest with at most 64 entries,
   524288 retained payload bytes, 131072 bytes per fact and 4096 bytes per
   diagnostic. Sizes are canonical CBOR bytes, including the fact envelope.
   An override declares :max-fact-bytes and :max-diagnostic-bytes using the
   same units. The caller owns that stream's retention and any rotation."
  (:require [dao.nao.wgpu.device :as device]
            [dao.nao.wgpu.mock :as mock]
            [dao.stream :as stream]
            [dao.stream.flow :as flow]
            #?(:jolt [dao.nao.wgpu.library :refer [library]])
            #?(:cljd [dao.nao.wgpu.native :as native])
            #?(:cljs [dao.nao.wgpu.web :as web]))
  #?(:cljs (:require-macros [dao.nao.wgpu :refer [pipe]])))


(def ^:private default-admission
  {:retention :evict-oldest
   :max-entries 64
   :max-retained-bytes 524288
   :max-fact-bytes 131072
   :max-diagnostic-bytes 4096})


#?(:clj
   (defmacro pipe
     [& positions]
     `(flow/pipe ~@positions)))


(def evaluate flow/evaluate)


(defn create-default-facts!
  "Create the owned facts destination used by open-gpu!."
  []
  (device/create-default-facts! default-admission))


(defn deposit!
  "Deposit a fact within the destination's declared admission limits."
  [facts fact]
  (device/deposit! facts fact))


(defn open-with!
  "Compose the selected constructor with facts creation and the initial cursor."
  [selection create-facts! create-gpu!]
  (device/open-with! selection create-facts! create-gpu!))


#?(:jolt
   (defn- native
     [entry]
     (require 'dao.nao.wgpu.native)
     (resolve entry))
   :cljd nil
   :clj
   (defn- native
     [entry]
     (requiring-resolve entry)))


#?(:jolt
   (defn open-stream
     [options]
     ((native 'dao.nao.wgpu.native/open-stream) options))
   :cljd
   (defn open-stream
     [options]
     (native/open-stream options))
   :clj
   (defn open-stream
     [options]
     ((native 'dao.nao.wgpu.native/open-stream) options))
   :cljs
   (defn open-stream
     [options]
     (web/open-stream options)))


#?(:jolt
   (defn poll!
     [handle]
     ((native 'dao.nao.wgpu.native/poll!) handle))
   :cljd
   (defn poll!
     [handle]
     (native/poll! handle))
   :clj
   (defn poll!
     [handle]
     ((native 'dao.nao.wgpu.native/poll!) handle))
   :cljs
   (defn poll!
     [_handle]
     nil))


#?(:jolt
   (defn- create-native!
     [selection facts]
     ((native 'dao.nao.wgpu.native/create!) selection facts))
   :cljd
   (defn- create-native!
     [selection facts]
     (native/create! selection facts))
   :clj
   #_{:clj-kondo/ignore [:unused-private-var]}
   (defn- create-native!
     [selection facts]
     ((native 'dao.nao.wgpu.native/create!) selection facts)))


(defn open-gpu!
  "Open a logical GPU and return its writer/closable and initial facts cursor."
  ([selection]
   (open-gpu! selection
              #?(:jolt (if (.exists (java.io.File. ^String library))
                         {:wgpu-rs create-native! :headless create-native!}
                         {})
                 :cljd (if (native/available?)
                         {:wgpu-rs create-native! :headless create-native!}
                         {})
                 :clj {}
                 :default {})))
  ([selection constructors]
   (if-not (and (map? selection) (device/valid-selection? selection))
     (stream/outcome-result :dao.stream/invalid-spec)
     (if-let [create! (get (assoc constructors :mock mock/create!) (:backend selection))]
       (open-with! selection create-default-facts! create!)
       (stream/outcome-result :dao.stream/not-found)))))
