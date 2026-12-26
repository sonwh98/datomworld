(ns dao.nao.wgpu.remote-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.host.text :as text]
            [dao.jing :as jing]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.remote :as wgpu-remote]
            [dao.stream :as stream]))


(def ^:private sample-wgsl
  "@vertex fn vs_main() -> @builtin(position) vec4<f32> { return vec4<f32>(0.0, 0.0, 0.0, 1.0); }
   @fragment fn fs_main() -> @location(0) vec4<f32> { return vec4<f32>(1.0, 0.0, 0.0, 1.0); }")


(def ^:private sample-wgsl-digest
  (jing/blake3-bytes (text/utf8-encode sample-wgsl)))


(defn- buffer-put-cmd
  [epoch req id size]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource
   :dao.nao.wgpu/epoch epoch
   :dao.nao.wgpu/request [req 0]
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/action :put
   :dao.nao.wgpu/kind :buffer
   :dao.nao.wgpu/size [size 0]
   :dao.nao.wgpu/next-revision [1 0]
   :dao.nao.wgpu/usage #{:copy-src :copy-dst :vertex :uniform}})


(defn- buffer-patch-cmd
  [epoch req id gen expected-rev next-rev]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource
   :dao.nao.wgpu/epoch epoch
   :dao.nao.wgpu/request [req 0]
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/action :patch
   :dao.nao.wgpu/kind :buffer
   :dao.nao.wgpu/generation gen
   :dao.nao.wgpu/expected-revision [expected-rev 0]
   :dao.nao.wgpu/next-revision [next-rev 0]
   :dao.nao.wgpu/offset [0 0]
   :dao.nao.wgpu/data "AAAAAA=="})


(defn- readback-cmd
  [epoch req id gen rev size]
  {:dao.nao.wgpu/op :dao.nao.wgpu/readback
   :dao.nao.wgpu/epoch epoch
   :dao.nao.wgpu/request [req 0]
   :dao.nao.wgpu/source {:resource id
                         :generation gen
                         :revision [rev 0]
                         :offset [0 0]
                         :size [size 0]}})


(defn- program-cmd
  [epoch req id]
  {:dao.nao.wgpu/op :dao.nao.wgpu/program
   :dao.nao.wgpu/epoch epoch
   :dao.nao.wgpu/request [req 0]
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/digest sample-wgsl-digest
   :dao.nao.wgpu/wgsl sample-wgsl
   :dao.nao.wgpu/bindings [[[0 0] :uniform #{:vertex :fragment} {:min-size 16}]]
   :dao.nao.wgpu/vertex []})


(defn- surface-configure-cmd
  [epoch req slot gen]
  {:dao.nao.wgpu/op :dao.nao.wgpu/surface
   :dao.nao.wgpu/epoch epoch
   :dao.nao.wgpu/request [req 0]
   :dao.nao.wgpu/slot slot
   :dao.nao.wgpu/action :configure
   :dao.nao.wgpu/generation gen
   :dao.nao.wgpu/extent [64 64]
   :dao.nao.wgpu/format :bgra8unorm
   :dao.nao.wgpu/alpha :opaque
   :dao.nao.wgpu/transfer :srgb})


(defn- surface-detach-cmd
  [epoch req slot gen]
  {:dao.nao.wgpu/op :dao.nao.wgpu/surface
   :dao.nao.wgpu/epoch epoch
   :dao.nao.wgpu/request [req 0]
   :dao.nao.wgpu/slot slot
   :dao.nao.wgpu/action :detach
   :dao.nao.wgpu/generation gen})


(defn- render-pass-cmd
  [epoch req prog-id buf-id buf-gen buf-rev slot surf-gen attempt]
  {:dao.nao.wgpu/op :dao.nao.wgpu/pass
   :dao.nao.wgpu/epoch epoch
   :dao.nao.wgpu/request [req 0]
   :dao.nao.wgpu/attempt attempt
   :dao.nao.wgpu/surface {:slot slot :generation surf-gen}
   :dao.nao.wgpu/present? true
   :dao.nao.wgpu/steps
   [{:kind :render
     :colors [{:target :surface :load :clear :clear [0 0 0 1] :store :store}]
     :ops [{:program prog-id
            :entry {:vertex "vs_main" :fragment "fs_main"}
            :state {:topology :triangle-list :targets [{:format :bgra8unorm}]}
            :bind {[0 0] {:resource buf-id :generation buf-gen :revision [buf-rev 0]
                          :offset [0 0] :size [64 0]}}
            :dao.nao.wgpu/stencil-reference 0
            :draw {:count 3}}]}]})


(defn- zero-data
  "Strict Base64 text for `n` zero bytes; `n` must be a multiple of three."
  [n]
  (apply str (repeat (quot (* 4 n) 3) "A")))


(defn- texture-put-cmd
  [epoch req id format]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource
   :dao.nao.wgpu/epoch epoch
   :dao.nao.wgpu/request [req 0]
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/action :put
   :dao.nao.wgpu/kind :texture
   :dao.nao.wgpu/format format
   :dao.nao.wgpu/extent [64 64 1]
   :dao.nao.wgpu/usage #{:sampled :copy-dst}
   :dao.nao.wgpu/mips 1
   :dao.nao.wgpu/samples 1
   :dao.nao.wgpu/dimension :2d
   :dao.nao.wgpu/next-revision [1 0]})


(defn- buffer-release-cmd
  [epoch req id gen rev]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource
   :dao.nao.wgpu/epoch epoch
   :dao.nao.wgpu/request [req 0]
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/action :release
   :dao.nao.wgpu/generation gen
   :dao.nao.wgpu/expected-revision [rev 0]})


(defn- setup-pair
  ([] (setup-pair {}))
  ([{:keys [device capabilities mock-options submit-policy remote-opts facts-capacity]
     :or {facts-capacity 256}}]
   (let [server (wgpu-remote/open-device
                  (cond-> {:capabilities (merge {:dao.nao.wgpu/features #{:timestamp-query}
                                                 :dao.nao.wgpu/surface-slots #{:main}
                                                 :dao.nao.wgpu/provider-bindings #{:lease/cam0}}
                                                capabilities)
                           :mock-options (merge {:surfaces {:main {:backings 2 :milestone :handoff}}}
                                                mock-options)
                           :facts-capacity facts-capacity}
                    device (assoc :device device)
                    submit-policy (assoc :submit-policy submit-policy)))
         chan (wgpu-remote/make-channel 256)
         client (wgpu-remote/open-client
                  {:channel (:channel chan)
                   :end (:client-end chan)
                   :identities (:identities server)
                   :remote-opts remote-opts})]
     {:server server :client client :chan chan})))


(defn- refusal
  "The typed reason when `result` is a refusal, else nil."
  [result]
  (when (= :dao.stream/refused (:dao.stream/outcome result))
    (:dao.nao.wgpu/reason result)))


(defn- violations
  "The violation maps in a refused result's detail."
  [result]
  (get-in result [:dao.nao.wgpu/detail :violations]))


(defn- violation-kinds
  [result]
  (into #{} (map :kind) (violations result)))


(defn- rejected?
  "True when `f` throws: composition validation refused the value it was given."
  [f]
  (try
    (f)
    false
    (catch #?(:cljd Object :cljs :default :default Exception) _
      true)))


(deftest negotiation-before-compile-and-capability-refusal
  (let [{:keys [server client chan]} (setup-pair)]
    (testing "Compilation and submission are refused before negotiation"
      (let [compile-gate (wgpu-remote/admit-compile! client)
            submit-gate (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/pre 256))
            raw-server-gate (stream/append! (get-in server [:streams :cmds])
                                            (buffer-put-cmd 1 1 :buf/pre 256))]
        (is (= :dao.stream/refused (:dao.stream/outcome compile-gate)))
        (is (= :not-negotiated (:dao.nao.wgpu/reason compile-gate)))
        (is (= :dao.stream/refused (:dao.stream/outcome submit-gate)))
        (is (= :not-negotiated (:dao.nao.wgpu/reason submit-gate)))
        (is (= :dao.stream/refused (:dao.stream/outcome raw-server-gate)))
        (is (= :not-negotiated (:dao.nao.wgpu/reason raw-server-gate)))
        (is (= 0 (:resources (wgpu-remote/device-accounting server))))))

    (testing "Refused capabilities return typed refusals with zero silent downgrade"
      (let [refused (wgpu-remote/negotiate!
                      server client chan
                      {:dao.nao.wgpu/contract-version 99
                       :dao.nao.wgpu/limits {:max-buffer-size 999999999999}
                       :dao.nao.wgpu/features #{:float16-filterable}
                       :dao.nao.wgpu/surface-slots #{:xr-right}
                       :dao.nao.wgpu/provider-bindings #{:lease/missing}})]
        (is (= :refused (:dao.nao.wgpu.remote/status refused)))
        (is (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event refused)))
        (is (= :capability-refused (:dao.nao.wgpu/reason refused)))
        (is (= {:requested 99 :offered 1} (get-in refused [:dao.nao.wgpu/detail :contract-version])))
        (is (contains? (get-in refused [:dao.nao.wgpu/detail :exceeded-limits]) :max-buffer-size))
        (is (= #{:float16-filterable} (get-in refused [:dao.nao.wgpu/detail :missing-features])))
        (is (= #{:xr-right} (get-in refused [:dao.nao.wgpu/detail :missing-surface-slots])))
        (is (= #{:lease/missing} (get-in refused [:dao.nao.wgpu/detail :missing-provider-bindings])))
        (is (= :refused (:status (wgpu-remote/client-state client))))
        (is (= :not-negotiated (:dao.nao.wgpu/reason (wgpu-remote/admit-compile! client))))))

    (testing "Valid negotiation over dao.stream.remote admits compilation and submission"
      (let [ok (wgpu-remote/negotiate!
                 server client chan
                 {:dao.nao.wgpu/contract-version 1
                  :dao.nao.wgpu/limits {:max-buffer-size 65536 :max-bind-groups 4}
                  :dao.nao.wgpu/features #{:timestamp-query}
                  :dao.nao.wgpu/surface-slots #{:main}
                  :dao.nao.wgpu/provider-bindings #{:lease/cam0}})
            gate (wgpu-remote/admit-compile! client)]
        (is (= :negotiated (:dao.nao.wgpu.remote/status ok)))
        (is (= 1 (:dao.nao.wgpu/epoch ok)))
        (is (= :dao.stream/ok (:dao.stream/outcome gate)))
        (is (= 1 (:dao.nao.wgpu/epoch gate)))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/ok 256)))))
        (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
          (is (some #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts))
          (is (= 1 (:resources (wgpu-remote/device-accounting server)))))))

    (wgpu-remote/close-client! client)))


(deftest executing-device-epoch-authority-and-atomic-stale-epoch-rejection
  (let [{:keys [server client chan]} (setup-pair)]
    (is (= 1 (wgpu-remote/device-epoch server)))
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/e1 256)))))
    (wgpu-remote/pump! server client chan)
    (is (= 1 (:resources (wgpu-remote/device-accounting server))))

    (testing "Reconnect strictly increments executing-device epoch and resets custody"
      (let [new-epoch (wgpu-remote/reconnect! server)]
        (is (= 2 new-epoch))
        (is (= 2 (wgpu-remote/device-epoch server)))
        (is (= 0 (:resources (wgpu-remote/device-accounting server))))))

    (testing "Stale-epoch write is rejected atomically before and after epoch-2 negotiation"
      ;; Even before epoch-2 negotiation, epoch-1 write fails with :not-negotiated
      (let [pre-neg (stream/append! (get-in server [:streams :cmds]) (buffer-put-cmd 1 2 :buf/stale-a 256))]
        (is (= :dao.stream/refused (:dao.stream/outcome pre-neg)))
        (is (= :not-negotiated (:dao.nao.wgpu/reason pre-neg)))
        (is (= 0 (:resources (wgpu-remote/device-accounting server)))))

      ;; Re-negotiate for epoch 2
      (let [neg2 (wgpu-remote/negotiate! server client chan {})]
        (is (= :negotiated (:dao.nao.wgpu.remote/status neg2)))
        (is (= 2 (:dao.nao.wgpu/epoch neg2))))

      ;; Stale epoch-1 write arriving over dao.stream.remote during epoch 2 is rejected atomically
      (let [before-acc (wgpu-remote/device-accounting server)
            _ (wgpu-remote/submit! client (buffer-put-cmd 1 2 :buf/stale-b 256))
            {:keys [facts]} (wgpu-remote/pump! server client chan)
            refusals (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) facts)]
        (is (some #(= :stale-epoch (:dao.nao.wgpu/reason %)) refusals))
        (is (some #(= 2 (:dao.nao.wgpu/epoch %)) refusals))
        (is (= before-acc (wgpu-remote/device-accounting server)))
        (is (= 0 (:resources (wgpu-remote/device-accounting server)))))

      ;; Valid epoch-2 write succeeds cleanly
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/e2 256)))))
      (wgpu-remote/pump! server client chan)
      (is (= 1 (:resources (wgpu-remote/device-accounting server)))))

    (wgpu-remote/close-client! client)))


(deftest no-physical-ids-across-epochs-requires-fresh-logical-rebinding
  (let [{:keys [server client chan]} (setup-pair)]
    (is (= :negotiated
           (:dao.nao.wgpu.remote/status
             (wgpu-remote/negotiate! server client chan {:dao.nao.wgpu/surface-slots #{:main}}))))
    ;; Mint resource, program, and surface in epoch 1
    (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/v 256))
    (wgpu-remote/submit! client (program-cmd 1 2 :prog/tri))
    (wgpu-remote/submit! client (surface-configure-cmd 1 3 :main 1))
    (wgpu-remote/pump! server client chan)

    (let [e1-handles (wgpu-remote/device-handles server)
          e1-buf-handle (get-in e1-handles [:resources :buf/v])
          e1-prog-handle (get-in e1-handles [:programs :prog/tri])
          e1-surf-handle (get-in e1-handles [:surfaces :main])]
      (is (= 1 (:dao.nao.wgpu/handle-epoch e1-buf-handle)))
      (is (= 1 (:dao.nao.wgpu/handle-epoch e1-prog-handle)))
      (is (= 1 (:dao.nao.wgpu/handle-epoch e1-surf-handle)))

      ;; Reconnect to epoch 2 and re-negotiate
      (is (= 2 (wgpu-remote/reconnect! server)))
      (is (= :negotiated
             (:dao.nao.wgpu.remote/status
               (wgpu-remote/negotiate! server client chan {:dao.nao.wgpu/surface-slots #{:main}}))))

      (testing "Explicit epoch-1 physical handles are rejected in epoch 2"
        (let [r-client (wgpu-remote/submit!
                         client
                         (assoc (buffer-put-cmd 2 1 :buf/other 256)
                                :dao.nao.wgpu/handle e1-buf-handle))
              r-server (stream/append!
                         (get-in server [:streams :cmds])
                         (assoc (buffer-put-cmd 2 1 :buf/other 256)
                                :dao.nao.wgpu/physical-id (:dao.nao.wgpu/physical-id e1-prog-handle)))]
          (is (= :dao.stream/refused (:dao.stream/outcome r-client)))
          (is (= :cross-epoch-handle (:dao.nao.wgpu/reason r-client)))
          (is (= :dao.stream/refused (:dao.stream/outcome r-server)))
          (is (= :cross-epoch-handle (:dao.nao.wgpu/reason r-server)))))

      (testing "Prior-epoch resource, program, and surface references are rejected before re-binding"
        (let [patch-ref (stream/append! (get-in server [:streams :cmds])
                                        (buffer-patch-cmd 2 1 :buf/v 1 1 2))
              rb-ref (stream/append! (get-in server [:streams :cmds])
                                     (readback-cmd 2 2 :buf/v 1 1 4))
              detach-ref (stream/append! (get-in server [:streams :cmds])
                                         (surface-detach-cmd 2 3 :main 2))
              pass-ref (stream/append! (get-in server [:streams :cmds])
                                       (render-pass-cmd 2 4 :prog/tri :buf/v 1 1 :main 1 :attempt/a1))]
          (doseq [r [patch-ref rb-ref detach-ref pass-ref]]
            (is (= :dao.stream/refused (:dao.stream/outcome r)))
            (is (= :cross-epoch-handle (:dao.nao.wgpu/reason r))))))

      (testing "Fresh logical re-binding in epoch 2 mints epoch-2 handles and admits execution"
        (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/v 256))
        (wgpu-remote/submit! client (program-cmd 2 2 :prog/tri))
        (wgpu-remote/submit! client (surface-configure-cmd 2 3 :main 1))
        (wgpu-remote/submit! client (render-pass-cmd 2 4 :prog/tri :buf/v 1 1 :main 1 :attempt/e2))
        (let [{:keys [facts]} (wgpu-remote/pump! server client chan)
              e2-handles (wgpu-remote/device-handles server)]
          (is (= 2 (get-in e2-handles [:resources :buf/v :dao.nao.wgpu/handle-epoch])))
          (is (= 2 (get-in e2-handles [:programs :prog/tri :dao.nao.wgpu/handle-epoch])))
          (is (= 2 (get-in e2-handles [:surfaces :main :dao.nao.wgpu/handle-epoch])))
          (is (some #(= :dao.nao.wgpu/presented (:dao.nao.wgpu/event %)) facts)))))

    (wgpu-remote/close-client! client)))


(deftest uncertain-submission-forbids-retry-until-epoch-advance
  (testing "Device-side :acceptance-unknown forbids retry on both client and executing device"
    (let [{:keys [server client chan]}
          (setup-pair {:submit-policy {:submit :unknown}})]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (let [cmd (buffer-put-cmd 1 1 :buf/uncertain 256)]
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client cmd))))
        (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
          (is (some #(= :dao.nao.wgpu/acceptance-unknown (:dao.nao.wgpu/event %)) facts)))

        ;; Client refuses retry and refuses compilation
        (let [retry-client (wgpu-remote/submit! client cmd)
              compile-gate (wgpu-remote/admit-compile! client)
              retry-server (stream/append! (get-in server [:streams :cmds]) cmd)]
          (is (= :dao.stream/refused (:dao.stream/outcome retry-client)))
          (is (= :uncertain-submission-no-retry (:dao.nao.wgpu/reason retry-client)))
          (is (= :dao.stream/refused (:dao.stream/outcome compile-gate)))
          (is (= :uncertain-submission-no-retry (:dao.nao.wgpu/reason compile-gate)))
          (is (= :dao.stream/refused (:dao.stream/outcome retry-server)))
          (is (= :uncertain-submission-no-retry (:dao.nao.wgpu/reason retry-server))))

        ;; Advancing epoch + re-negotiating clears quarantine for fresh work
        (is (= 2 (wgpu-remote/reconnect! server {:submit-policy {:submit :accept}})))
        (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client))))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/fresh 256)))))
        (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
          (is (some #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts))
          (is (= 1 (:resources (wgpu-remote/device-accounting server))))))
      (wgpu-remote/close-client! client)))

  (testing "Transport-side timeout/disconnect (:append-unknown) forbids retry until reconnect"
    (let [{:keys [server client chan]}
          (setup-pair {:remote-opts {:dao.stream.remote/give-up-after 50}})]
      ;; Set initial clock and negotiate
      (wgpu-remote/step-link! client 0)
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      ;; Submit a command but DO NOT pump server (simulating network partition / timeout)
      (let [cmd (buffer-put-cmd 1 1 :buf/lost-in-flight 256)]
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client cmd))))
        ;; Expire the remote link
        (let [step-res (wgpu-remote/step-link! client 100)]
          (is (true? (:dao.stream.remote/channel-gone? step-res)))
          (is (true? (:uncertain-epoch? (wgpu-remote/client-state client)))))
        ;; Retrying the uncertain submission is explicitly forbidden
        (let [retry (wgpu-remote/submit! client cmd)]
          (is (= :dao.stream/refused (:dao.stream/outcome retry)))
          (is (= :uncertain-submission-no-retry (:dao.nao.wgpu/reason retry))))
        ;; Reconnect on executing device + fresh channel + re-negotiate recovers cleanly
        (is (= 2 (wgpu-remote/reconnect! server)))
        (let [chan2 (wgpu-remote/make-channel 256)]
          (wgpu-remote/rebind-channel! client (:channel chan2) (:client-end chan2))
          (wgpu-remote/step-link! client 200)
          (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan2 {}))))
          (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/recovered 256)))))
          (let [{:keys [facts]} (wgpu-remote/pump! server client chan2)]
            (is (some #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts))
            (is (= 1 (:resources (wgpu-remote/device-accounting server)))))))
      (wgpu-remote/close-client! client))))


;; =============================================================================
;; P4-R3 R2 regressions. Each test below reproduced a blocking or architectural
;; defect in the architect review (1798240100) before its fix.
;; =============================================================================

(deftest handshake-replies-correlate-with-the-pending-handshake
  (let [{:keys [server client chan]}
        (setup-pair {:remote-opts {:dao.stream.remote/give-up-after 50}})
        chan2 (wgpu-remote/make-channel 256)]
    (wgpu-remote/step-link! client 0)
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/a 256)))))
    (is (true? (:dao.stream.remote/channel-gone? (wgpu-remote/step-link! client 100))))
    (is (true? (:uncertain-epoch? (wgpu-remote/client-state client))))

    (testing "Rebinding drains the historical handshake reply without consuming it"
      ;; A handshake requested over the dead channel is refused until rebound.
      (is (= :transport-disconnected (refusal (wgpu-remote/request-negotiation! client {}))))
      (is (nil? (:pending-handshake (wgpu-remote/client-state client))))
      (let [chan-mid (wgpu-remote/make-channel 256)]
        (wgpu-remote/rebind-channel! client (:channel chan-mid) (:client-end chan-mid))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/request-negotiation! client {}))))
        (is (some? (:pending-handshake (wgpu-remote/client-state client)))))
      (wgpu-remote/rebind-channel! client (:channel chan2) (:client-end chan2))
      (is (nil? (:pending-handshake (wgpu-remote/client-state client))))
      (wgpu-remote/pump! server client chan2)
      (is (= :unnegotiated (:status (wgpu-remote/client-state client))))
      (is (nil? (:pending-handshake (wgpu-remote/client-state client))))
      (is (true? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (is (= :not-negotiated (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/a 256))))))

    (testing "A reply to a handshake this client never requested is never consumed"
      (stream/append! (get-in server [:streams :control-replies])
                      {:dao.nao.wgpu.remote/status :negotiated
                       :dao.nao.wgpu.remote/handshake-id [:forged 1]
                       :dao.nao.wgpu/device (:device server)
                       :dao.nao.wgpu/epoch 7
                       :dao.nao.wgpu/contract-version 1})
      (wgpu-remote/pump! server client chan2)
      (is (= :unnegotiated (:status (wgpu-remote/client-state client))))
      (is (= 1 (:device-epoch (wgpu-remote/client-state client)))))

    (testing "A fresh handshake in the same epoch restores the session, not the quarantine"
      (let [again (wgpu-remote/negotiate! server client chan2 {})]
        (is (= :negotiated (:dao.nao.wgpu.remote/status again)))
        (is (= 1 (:dao.nao.wgpu/epoch again))))
      (is (= :negotiated (:status (wgpu-remote/client-state client))))
      (is (nil? (:pending-handshake (wgpu-remote/client-state client))))
      (is (true? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= :uncertain-submission-no-retry (refusal (wgpu-remote/admit-compile! client))))
      (is (= :uncertain-submission-no-retry
             (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/a 256)))))
      (is (= :uncertain-submission-no-retry
             (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 2 :buf/other 256))))))

    (testing "Only a handshake negotiating a strictly newer epoch clears the quarantine"
      (is (= 2 (wgpu-remote/reconnect! server)))
      (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan2 {}))))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= {} (:uncertain-epochs (wgpu-remote/client-state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/fresh 256)))))
      (is (pos? (count (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                               (:facts (wgpu-remote/pump! server client chan2))))))
      (is (= 1 (:resources (wgpu-remote/device-accounting server)))))
    (wgpu-remote/close-client! client)))


(deftest another-clients-historical-reply-is-never-consumed
  (let [{:keys [server client chan]} (setup-pair {:device "shared-device"})
        chan2 (wgpu-remote/make-channel 256)
        client2 (wgpu-remote/open-client {:channel (:channel chan2)
                                          :end (:client-end chan2)
                                          :identities (:identities server)})]
    ;; The device keeps its reply to the first client's handshake 1, negotiated
    ;; at epoch 1, in the stream every client reads.
    (is (= 1 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
    (is (= 2 (wgpu-remote/reconnect! server)))
    ;; The second client's first handshake is its own handshake number 1 too.
    (let [reply (wgpu-remote/negotiate! server client2 chan2 {})]
      (is (= :negotiated (:dao.nao.wgpu.remote/status reply)))
      (is (= 2 (:dao.nao.wgpu/epoch reply)))
      (is (= "shared-device" (:dao.nao.wgpu/device reply))))
    (is (= 2 (:epoch (wgpu-remote/client-state client2))))
    (is (= 2 (:device-epoch (wgpu-remote/client-state client2))))
    (wgpu-remote/close-client! client)
    (wgpu-remote/close-client! client2)))


(deftest a-delayed-reply-naming-a-superseded-epoch-is-discarded
  (let [{:keys [server client chan]} (setup-pair)
        step! (fn []
                (swap! (:mirror-cursor chan)
                       #(wgpu-remote/serve-step! server (:reader (:server-end chan)) % (:writer (:server-end chan)))))]
    (is (= 1 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
    ;; A renegotiation is requested and answered at epoch 1. The device then
    ;; reconnects before the client has read that reply or any fact.
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/request-negotiation! client {}))))
    (dotimes [_ 4] (step!))
    (is (some? (:pending-handshake (wgpu-remote/client-state client))))
    (is (= 2 (wgpu-remote/reconnect! server)))
    (dotimes [_ 8] (step!) (wgpu-remote/poll-facts! client))
    (is (= :lost (:status (wgpu-remote/client-state client))))
    (is (= 2 (:device-epoch (wgpu-remote/client-state client))))
    (is (some? (:pending-handshake (wgpu-remote/client-state client))))
    ;; The reply to the client's own pending handshake finally arrives, naming
    ;; the epoch the device has left. It is this client's reply and still stale.
    (let [polls (mapv (fn [_] (step!) (wgpu-remote/poll-negotiation! client)) (range 8))]
      (is (pos? (count (filter #(= :discarded-reply (:dao.nao.wgpu.remote/status %)) polls)))))
    (is (= :lost (:status (wgpu-remote/client-state client))))
    (is (= 1 (:epoch (wgpu-remote/client-state client))))
    (is (nil? (:pending-handshake (wgpu-remote/client-state client))))
    (is (= 1 (:dao.nao.wgpu/epoch (:discarded-reply (wgpu-remote/client-state client)))))
    (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
    (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
    (is (= :negotiated (:status (wgpu-remote/client-state client))))
    (wgpu-remote/close-client! client)))


(deftest same-epoch-renegotiation-preserves-quarantine
  (let [{:keys [server client chan]} (setup-pair {:submit-policy {:submit :unknown}})]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/uncertain 256)))))
    (is (pos? (count (filter #(= :dao.nao.wgpu/acceptance-unknown (:dao.nao.wgpu/event %))
                             (:facts (wgpu-remote/pump! server client chan))))))
    (is (true? (:uncertain-epoch? (wgpu-remote/client-state client))))

    (testing "Renegotiating in the quarantined epoch leaves the quarantine in place"
      (let [again (wgpu-remote/negotiate! server client chan {})]
        (is (= :negotiated (:dao.nao.wgpu.remote/status again)))
        (is (= 1 (:dao.nao.wgpu/epoch again)))
        (is (= #{1} (:dao.nao.wgpu.remote/quarantined-epochs again))))
      (is (= :negotiated (:status (wgpu-remote/client-state client))))
      (is (true? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= :uncertain-submission-no-retry (refusal (wgpu-remote/admit-compile! client))))
      (is (= :uncertain-submission-no-retry
             (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/uncertain 256)))))
      (is (= :uncertain-submission-no-retry
             (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 2 :buf/fresh 256))))))

    (testing "Advancing the epoch and re-handshaking recovers"
      (is (= 2 (wgpu-remote/reconnect! server {:submit-policy {:submit :accept}})))
      (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client)))))
    (wgpu-remote/close-client! client))

  (testing "The handshake carries the device's own quarantine before any fact is read"
    (let [{:keys [server client chan]} (setup-pair {:submit-policy {:submit :unknown}})]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/uncertain 256)))))
      ;; The device executes the command; the client reads none of its facts.
      (dotimes [_ 4]
        (swap! (:mirror-cursor chan)
               #(wgpu-remote/serve-step! server (:reader (:server-end chan)) % (:writer (:server-end chan)))))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= #{1} (:dao.nao.wgpu.remote/quarantined-epochs (wgpu-remote/negotiate! server client chan {}))))
      (is (true? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (contains? (get (:uncertain-epochs (wgpu-remote/client-state client)) 1) :device-quarantine))
      (is (= :uncertain-submission-no-retry (refusal (wgpu-remote/admit-compile! client))))
      (wgpu-remote/close-client! client))))


(deftest stale-epoch-uncertainty-never-quarantines-a-newer-epoch
  (testing "Replayed: retained epoch-1 facts read again after a rebind"
    (let [{:keys [server client chan]} (setup-pair {:submit-policy {:submit :unknown}})
          chan2 (wgpu-remote/make-channel 256)]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/uncertain 256)))))
      (is (pos? (count (filter #(= :dao.nao.wgpu/acceptance-unknown (:dao.nao.wgpu/event %))
                               (:facts (wgpu-remote/pump! server client chan))))))
      (is (true? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= 2 (wgpu-remote/reconnect! server {:submit-policy {:submit :accept}})))
      (wgpu-remote/rebind-channel! client (:channel chan2) (:client-end chan2))
      (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan2 {}))))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan2)]
        (is (pos? (count (filter #(= :dao.nao.wgpu/acceptance-unknown (:dao.nao.wgpu/event %)) facts))))
        (is (pos? (count (filter #(= :dao.nao.wgpu/lost (:dao.nao.wgpu/event %)) facts)))))
      (is (= :negotiated (:status (wgpu-remote/client-state client))))
      (is (= 2 (:epoch (wgpu-remote/client-state client))))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      ;; The old uncertainty stays on record, under the epoch it belongs to.
      (is (= #{1} (into #{} (comp (map key) (map first))
                        (:uncertain-requests (wgpu-remote/client-state client)))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/fresh 256)))))
      (is (pos? (count (filter #(and (= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                                     (= 2 (:dao.nao.wgpu/epoch %)))
                               (:facts (wgpu-remote/pump! server client chan2))))))
      (wgpu-remote/close-client! client)))

  (testing "Delayed: epoch-1 facts first read while negotiated at epoch 2"
    (let [{:keys [server client chan]} (setup-pair {:submit-policy {:submit :unknown}})]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/uncertain 256)))))
      (dotimes [_ 4]
        (swap! (:mirror-cursor chan)
               #(wgpu-remote/serve-step! server (:reader (:server-end chan)) % (:writer (:server-end chan)))))
      (is (= 2 (wgpu-remote/reconnect! server {:submit-policy {:submit :accept}})))
      (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
        (is (pos? (count (filter #(= :dao.nao.wgpu/acceptance-unknown (:dao.nao.wgpu/event %)) facts))))
        (is (= [1 1 1 1 2] (mapv :dao.nao.wgpu/epoch facts))))
      (is (= :negotiated (:status (wgpu-remote/client-state client))))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client))))
      (wgpu-remote/close-client! client)))

  (testing "A fresh uncertainty in the newer epoch does quarantine that epoch"
    (let [{:keys [server client chan]} (setup-pair {:submit-policy {:submit :unknown}})]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/uncertain-1 256))
      (wgpu-remote/pump! server client chan)
      (is (= 2 (wgpu-remote/reconnect! server)))
      (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/uncertain-2 256))
      (wgpu-remote/pump! server client chan)
      (is (= {2 #{:acceptance-unknown}}
             (:uncertain-epochs (wgpu-remote/client-state client))))
      (is (= :uncertain-submission-no-retry
             (refusal (wgpu-remote/submit! client (buffer-put-cmd 2 2 :buf/fresh 256)))))
      (wgpu-remote/close-client! client))))


(deftest negotiated-capabilities-are-enforced-before-execution
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-buffer-size 64}}})]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (let [contract (:contract (wgpu-remote/client-state client))]
      (is (= 64 (get-in contract [:dao.nao.wgpu/limits :max-buffer-size])))
      (is (= #{} (:dao.nao.wgpu/surface-slots contract))))

    (testing "The client refuses a buffer beyond the negotiated maximum"
      (let [over (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/over 256))]
        (is (= :capability-refused (refusal over)))
        (is (contains? (violation-kinds over) :max-buffer-size)))
      (let [patch (wgpu-remote/submit!
                    client (assoc (buffer-patch-cmd 1 2 :buf/patch 1 1 2)
                                  :dao.nao.wgpu/data (zero-data 96)))]
        (is (= :capability-refused (refusal patch)))
        (is (contains? (violation-kinds patch) :max-buffer-size))))

    (testing "The client refuses a surface slot that was never negotiated"
      (let [surface (wgpu-remote/submit! client (surface-configure-cmd 1 3 :main 1))]
        (is (= :capability-refused (refusal surface)))
        (is (contains? (violation-kinds surface) :missing-surface-slot)))
      (let [pass (wgpu-remote/submit! client (render-pass-cmd 1 4 :prog/tri :buf/u 1 1 :main 1 :attempt/a))]
        (is (= :capability-refused (refusal pass)))
        (is (contains? (violation-kinds pass) :missing-surface-slot))))

    (testing "The executing device refuses the same commands atomically, before execution"
      (is (= :capability-refused
             (:dao.nao.wgpu/reason (stream/append! (get-in server [:streams :cmds]) (buffer-put-cmd 1 5 :buf/over 256)))))
      (is (= :capability-refused
             (:dao.nao.wgpu/reason (stream/append! (get-in server [:streams :cmds]) (surface-configure-cmd 1 6 :main 1)))))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)
            refused (filter #(= :capability-refused (:dao.nao.wgpu/reason %)) facts)]
        (is (= 2 (count refused)))
        (is (every? #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) refused))
        (is (not-any? #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts)))
      (is (= {:resources {} :programs {} :surfaces {}} (wgpu-remote/device-handles server)))
      (is (= 0 (:resources (wgpu-remote/device-accounting server)))))

    (testing "A command inside the negotiated contract executes, and one byte over does not"
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 7 :buf/within 64)))))
      (is (= :capability-refused (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 8 :buf/over-by-one 65)))))
      (is (pos? (count (filter #(and (= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                                     (= [7 0] (:dao.nao.wgpu/request %)))
                               (:facts (wgpu-remote/pump! server client chan))))))
      (is (= 1 (:resources (wgpu-remote/device-accounting server)))))

    (testing "Negotiating the surface slot admits it"
      (is (= :negotiated (:dao.nao.wgpu.remote/status
                           (wgpu-remote/negotiate! server client chan {:dao.nao.wgpu/surface-slots #{:main}}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (surface-configure-cmd 1 9 :main 1)))))
      (is (pos? (count (filter #(and (= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                                     (= [9 0] (:dao.nao.wgpu/request %)))
                               (:facts (wgpu-remote/pump! server client chan))))))
      (is (= 1 (:surfaces (wgpu-remote/device-accounting server)))))
    (wgpu-remote/close-client! client)))


(deftest capability-violations-cover-every-command-kind
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-buffer-size 64
                                                          :max-texture-dimension-2d 128
                                                          :max-bind-groups 2
                                                          :max-resources 1}}})
        refused-kind (fn [cmd]
                       (let [r (wgpu-remote/submit! client cmd)]
                         (is (= :capability-refused (refusal r)))
                         (violation-kinds r)))]
    (is (= :negotiated (:dao.nao.wgpu.remote/status
                         (wgpu-remote/negotiate! server client chan {:dao.nao.wgpu/surface-slots #{:main}}))))
    (testing "Image extents against :max-texture-dimension-2d"
      (is (contains? (refused-kind (assoc (texture-put-cmd 1 10 :tex/wide :rgba8unorm)
                                          :dao.nao.wgpu/extent [256 64 1]))
                     :max-texture-dimension-2d))
      (is (contains? (refused-kind (assoc (surface-configure-cmd 1 11 :main 1)
                                          :dao.nao.wgpu/extent [64 256]))
                     :max-texture-dimension-2d)))
    (testing "Features a command needs must be negotiated"
      (let [bc (wgpu-remote/submit! client (texture-put-cmd 1 12 :tex/bc :bc1-rgba-unorm))]
        (is (= #{:missing-feature} (violation-kinds bc)))
        (is (= :texture-compression-bc (:feature (first (violations bc))))))
      (let [f16 (wgpu-remote/submit!
                  client (assoc-in (render-pass-cmd 1 13 :prog/tri :buf/u 1 1 :main 1 :attempt/f16)
                                   [:dao.nao.wgpu/steps 0 :ops 0 :constants]
                                   {"halves" {:type :f16 :value 1.0}}))]
        (is (= #{:missing-feature} (violation-kinds f16)))
        (is (= :shader-f16 (:feature (first (violations f16)))))))
    (testing "Provider bindings and bind groups"
      (is (contains? (refused-kind (assoc (texture-put-cmd 1 14 :tex/leased :rgba8unorm)
                                          :dao.nao.wgpu/lease :lease/cam0))
                     :missing-provider-binding))
      (is (contains? (refused-kind (assoc (program-cmd 1 15 :prog/bg)
                                          :dao.nao.wgpu/bindings [[[2 0] :uniform #{:vertex} {:min-size 16}]]))
                     :max-bind-groups))
      (is (contains? (refused-kind
                       (assoc-in (render-pass-cmd 1 16 :prog/tri :buf/u 1 1 :main 1 :attempt/bg)
                                 [:dao.nao.wgpu/steps 0 :ops 0 :bind]
                                 {[2 0] {:resource :buf/u :generation 1 :revision [1 0]}}))
                     :max-bind-groups)))
    (testing "Buffer byte ranges: readback, buffer uploads and buffer copies"
      (is (contains? (refused-kind (readback-cmd 1 17 :buf/u 1 1 128)) :max-buffer-size))
      (is (contains? (refused-kind (assoc-in (readback-cmd 1 170 :buf/u 1 1 4)
                                             [:dao.nao.wgpu/source :offset] [128 0]))
                     :max-buffer-size))
      (is (contains? (refused-kind (assoc-in (readback-cmd 1 171 :buf/u 1 1 32)
                                             [:dao.nao.wgpu/source :offset] [48 0]))
                     :max-buffer-size))
      (is (contains? (refused-kind (assoc-in (readback-cmd 1 172 :buf/u 1 1 1)
                                             [:dao.nao.wgpu/source :offset] [4294967295 4294967295]))
                     :max-buffer-size))
      (is (contains? (refused-kind
                       (assoc (render-pass-cmd 1 18 :prog/tri :buf/u 1 1 :main 1 :attempt/upload)
                              :dao.nao.wgpu/uploads
                              [{:resource :buf/u
                                :generation 1
                                :expected-revision [1 0]
                                :next-revision [2 0]
                                :data (zero-data 96)}]))
                     :max-buffer-size))
      (is (contains? (refused-kind
                       (update (render-pass-cmd 1 19 :prog/tri :buf/u 1 1 :main 1 :attempt/copy)
                               :dao.nao.wgpu/steps conj
                               {:kind :copy
                                :op :buffer-to-buffer
                                :source {:resource :buf/u :generation 1 :revision [1 0]}
                                :destination {:resource :buf/u :generation 1 :revision [1 0] :next-revision [2 0]}
                                :size [96 0]}))
                     :max-buffer-size))
      (is (contains? (refused-kind
                       (update (render-pass-cmd 1 190 :prog/tri :buf/u 1 1 :main 1 :attempt/copy-src)
                               :dao.nao.wgpu/steps conj
                               {:kind :copy
                                :op :buffer-to-buffer
                                :source {:resource :buf/u :generation 1 :revision [1 0] :offset [48 0]}
                                :destination {:resource :buf/u :generation 1 :revision [1 0] :next-revision [2 0] :offset [0 0]}
                                :size [32 0]}))
                     :max-buffer-size))
      (is (contains? (refused-kind
                       (update (render-pass-cmd 1 191 :prog/tri :buf/u 1 1 :main 1 :attempt/copy-dst)
                               :dao.nao.wgpu/steps conj
                               {:kind :copy
                                :op :buffer-to-buffer
                                :source {:resource :buf/u :generation 1 :revision [1 0] :offset [0 0]}
                                :destination {:resource :buf/u :generation 1 :revision [1 0] :next-revision [2 0] :offset [48 0]}
                                :size [32 0]}))
                     :max-buffer-size))
      (is (contains? (refused-kind
                       (update (render-pass-cmd 1 192 :prog/tri :buf/u 1 1 :main 1 :attempt/copy-overflow)
                               :dao.nao.wgpu/steps conj
                               {:kind :copy
                                :op :buffer-to-buffer
                                :source {:resource :buf/u :generation 1 :revision [1 0] :offset [4294967295 4294967295]}
                                :destination {:resource :buf/u :generation 1 :revision [1 0] :next-revision [2 0] :offset [0 0]}
                                :size [1 0]}))
                     :max-buffer-size)))
    (testing "The executing device holds the same line on its own ingress"
      (is (= :capability-refused
             (:dao.nao.wgpu/reason
               (stream/append! (get-in server [:streams :cmds])
                               (assoc (buffer-patch-cmd 1 20 :buf/u 1 1 2) :dao.nao.wgpu/data (zero-data 96))))))
      (is (= :capability-refused
             (:dao.nao.wgpu/reason
               (stream/append! (get-in server [:streams :cmds]) (texture-put-cmd 1 21 :tex/bc :bc3-rgba-unorm)))))
      (is (= :capability-refused
             (:dao.nao.wgpu/reason
               (stream/append! (get-in server [:streams :cmds])
                               (assoc-in (readback-cmd 1 22 :buf/u 1 1 4)
                                         [:dao.nao.wgpu/source :offset] [128 0])))))
      (is (= :capability-refused
             (:dao.nao.wgpu/reason
               (stream/append! (get-in server [:streams :cmds])
                               (update (render-pass-cmd 1 23 :prog/tri :buf/u 1 1 :main 1 :attempt/dev-copy)
                                       :dao.nao.wgpu/steps conj
                                       {:kind :copy
                                        :op :buffer-to-buffer
                                        :source {:resource :buf/u :generation 1 :revision [1 0] :offset [0 0]}
                                        :destination {:resource :buf/u :generation 1 :revision [1 0] :next-revision [2 0] :offset [48 0]}
                                        :size [32 0]}))))))
    (testing "Residency (:max-resources) is enforced bilaterally on client and device"
      (wgpu-remote/pump! server client chan)
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 30 :buf/first 64)))))
      (let [client-refusal (wgpu-remote/submit! client (buffer-put-cmd 1 31 :buf/second 64))]
        (is (= :capability-refused (refusal client-refusal)))
        (is (contains? (violation-kinds client-refusal) :max-resources)))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
        (is (= [[30 0]]
               (mapv :dao.nao.wgpu/request (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts)))))
      (let [device-refusal (stream/append! (get-in server [:streams :cmds])
                                           (buffer-put-cmd 1 32 :buf/second 64))]
        (is (= :capability-refused (refusal device-refusal)))
        (is (contains? (violation-kinds device-refusal) :max-resources)))
      (is (= 1 (:resources (wgpu-remote/device-accounting server)))))
    (wgpu-remote/close-client! client)))


(deftest negotiated-max-in-flight-enforced-bilaterally
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-in-flight 1}}
                     :submit-policy {:complete? false}})]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (testing "Client refuses a second outstanding submission before pump"
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/a 64)))))
      (let [second-res (wgpu-remote/submit! client (buffer-put-cmd 1 2 :buf/b 64))]
        (is (= :capability-refused (refusal second-res)))
        (is (contains? (violation-kinds second-res) :max-in-flight))))
    (testing "Both client and device refuse while the first submission remains pending on the device"
      (wgpu-remote/pump! server client chan)
      (is (= 1 (:in-flight (wgpu-remote/device-accounting server))))
      (let [client-refusal (wgpu-remote/submit! client (buffer-put-cmd 1 3 :buf/c 64))]
        (is (= :capability-refused (refusal client-refusal)))
        (is (contains? (violation-kinds client-refusal) :max-in-flight)))
      (let [device-refusal (stream/append! (get-in server [:streams :cmds])
                                           (buffer-put-cmd 1 4 :buf/d 64))]
        (is (= :capability-refused (refusal device-refusal)))
        (is (contains? (violation-kinds device-refusal) :max-in-flight))))
    (wgpu-remote/close-client! client)))


(deftest pitched-texture-copy-enforced-bilaterally
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-buffer-size 64}}})
        b2t-272 (fn [req buf-gen tex-gen]
                  {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                   :dao.nao.wgpu/epoch 1
                   :dao.nao.wgpu/request [req 0]
                   :dao.nao.wgpu/steps
                   [{:kind :copy
                     :op :buffer-to-texture
                     :source {:resource :buf/src :generation buf-gen :revision [1 0]}
                     :destination {:resource :tex/dst :generation tex-gen
                                   :dao.nao.wgpu/expected-revision [1 0]
                                   :dao.nao.wgpu/next-revision [2 0]}
                     :extent [4 2 1]
                     :layout {:bytes-per-row 256 :rows-per-image 2}}]})
        t2b-272 (fn [req buf-gen tex-gen]
                  {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                   :dao.nao.wgpu/epoch 1
                   :dao.nao.wgpu/request [req 0]
                   :dao.nao.wgpu/steps
                   [{:kind :copy
                     :op :texture-to-buffer
                     :source {:resource :tex/dst :generation tex-gen :revision [1 0]}
                     :destination {:resource :buf/src :generation buf-gen
                                   :dao.nao.wgpu/expected-revision [1 0]
                                   :dao.nao.wgpu/next-revision [2 0]}
                     :extent [4 2 1]
                     :layout {:bytes-per-row 256 :rows-per-image 2}}]})]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/src 64)))))
    (is (= :dao.stream/ok
           (:dao.stream/outcome
             (wgpu-remote/submit! client
                                  (assoc (texture-put-cmd 1 2 :tex/dst :rgba8unorm)
                                         :dao.nao.wgpu/extent [16 2 1]
                                         :dao.nao.wgpu/usage #{:copy-src :copy-dst :sampled})))))
    (wgpu-remote/pump! server client chan)
    (let [handles (wgpu-remote/device-handles server)
          buf-gen (get-in handles [:resources :buf/src :dao.nao.wgpu/generation])
          tex-gen (get-in handles [:resources :tex/dst :dao.nao.wgpu/generation])]
      (testing "272-byte pitched buffer-to-texture copy is refused under a 64-byte limit on client and device"
        (let [client-res (wgpu-remote/submit! client (b2t-272 3 buf-gen tex-gen))
              device-res (stream/append! (get-in server [:streams :cmds]) (b2t-272 4 buf-gen tex-gen))]
          (is (= :capability-refused (refusal client-res)))
          (is (= #{:max-buffer-size} (violation-kinds client-res)))
          (is (= [272 0] (:size (first (violations client-res)))))
          (is (= :capability-refused (refusal device-res)))
          (is (= #{:max-buffer-size} (violation-kinds device-res)))
          (is (= [272 0] (:size (first (violations device-res)))))))
      (testing "272-byte pitched texture-to-buffer copy is refused under a 64-byte limit on client and device"
        (let [client-res (wgpu-remote/submit! client (t2b-272 5 buf-gen tex-gen))
              device-res (stream/append! (get-in server [:streams :cmds]) (t2b-272 6 buf-gen tex-gen))]
          (is (= :capability-refused (refusal client-res)))
          (is (= #{:max-buffer-size} (violation-kinds client-res)))
          (is (= [272 0] (:size (first (violations client-res)))))
          (is (= :capability-refused (refusal device-res)))
          (is (= #{:max-buffer-size} (violation-kinds device-res)))
          (is (= [272 0] (:size (first (violations device-res)))))))
      (testing "Smaller explicit :size and u64-overflowing layout :offset are refused bilaterally"
        (let [small-size-cmd (assoc-in (b2t-272 7 buf-gen tex-gen) [:dao.nao.wgpu/steps 0 :size] [32 0])
              overflow-cmd (assoc-in (b2t-272 8 buf-gen tex-gen)
                                     [:dao.nao.wgpu/steps 0 :layout :offset] [4294967295 4294967295])]
          (is (= #{:max-buffer-size} (violation-kinds (wgpu-remote/submit! client small-size-cmd))))
          (is (= #{:max-buffer-size} (violation-kinds (stream/append! (get-in server [:streams :cmds]) small-size-cmd))))
          (is (= #{:max-buffer-size} (violation-kinds (wgpu-remote/submit! client overflow-cmd))))
          (is (= #{:max-buffer-size} (violation-kinds (stream/append! (get-in server [:streams :cmds]) overflow-cmd))))))
      (testing "Compliant 64-byte single-row pitched copy succeeds on both client and device"
        (let [ok-cmd {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                      :dao.nao.wgpu/epoch 1
                      :dao.nao.wgpu/request [9 0]
                      :dao.nao.wgpu/steps
                      [{:kind :copy
                        :op :buffer-to-texture
                        :source {:resource :buf/src :generation buf-gen :revision [1 0]}
                        :destination {:resource :tex/dst :generation tex-gen
                                      :dao.nao.wgpu/expected-revision [1 0]
                                      :dao.nao.wgpu/next-revision [2 0]}
                        :extent [16 1 1]
                        :layout {:bytes-per-row 256 :rows-per-image 1}}]}]
          (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client ok-cmd))))
          (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
            (is (some #(and (= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                            (= [9 0] (:dao.nao.wgpu/request %)))
                      facts)))))
      (testing "Omitted step :extent uses resident texture extent, ignoring untrusted ref :extent"
        (is (= :dao.stream/ok
               (:dao.stream/outcome
                 (wgpu-remote/submit! client
                                      (assoc (texture-put-cmd 1 10 :tex/four-by-two :rgba8unorm)
                                             :dao.nao.wgpu/extent [4 2 1]
                                             :dao.nao.wgpu/usage #{:copy-src :copy-dst :sampled})))))
        (wgpu-remote/pump! server client chan)
        (let [tex42-gen (get-in (wgpu-remote/device-handles server)
                                [:resources :tex/four-by-two :dao.nao.wgpu/generation])
              spoofed-b2t (fn [req]
                            {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                             :dao.nao.wgpu/epoch 1
                             :dao.nao.wgpu/request [req 0]
                             :dao.nao.wgpu/steps
                             [{:kind :copy
                               :op :buffer-to-texture
                               :source {:resource :buf/src :generation buf-gen :revision [1 0]}
                               :destination {:resource :tex/four-by-two :generation tex42-gen
                                             :extent [4 1 1]
                                             :dao.nao.wgpu/expected-revision [1 0]
                                             :dao.nao.wgpu/next-revision [2 0]}
                               :layout {:bytes-per-row 256 :rows-per-image 2}}]})
              spoofed-t2b (fn [req]
                            {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                             :dao.nao.wgpu/epoch 1
                             :dao.nao.wgpu/request [req 0]
                             :dao.nao.wgpu/steps
                             [{:kind :copy
                               :op :texture-to-buffer
                               :source {:resource :tex/four-by-two :generation tex42-gen
                                        :extent [4 1 1]
                                        :revision [1 0]}
                               :destination {:resource :buf/src :generation buf-gen
                                             :dao.nao.wgpu/expected-revision [1 0]
                                             :dao.nao.wgpu/next-revision [2 0]}
                               :layout {:bytes-per-row 256 :rows-per-image 2}}]})]
          (doseq [[client-cmd device-cmd] [[(spoofed-b2t 11) (spoofed-b2t 12)]
                                           [(spoofed-t2b 13) (spoofed-t2b 14)]]]
            (let [client-res (wgpu-remote/submit! client client-cmd)
                  device-res (stream/append! (get-in server [:streams :cmds]) device-cmd)]
              (is (= :capability-refused (refusal client-res)))
              (is (= #{:max-buffer-size} (violation-kinds client-res)))
              (is (= [272 0] (:size (first (violations client-res)))))
              (is (= :capability-refused (refusal device-res)))
              (is (= #{:max-buffer-size} (violation-kinds device-res)))
              (is (= [272 0] (:size (first (violations device-res))))))))))
    (wgpu-remote/close-client! client)))


(deftest continuous-client-in-flight-reservation-across-transport-ack
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-in-flight 1}}
                     :submit-policy {:complete? false}})
        {:keys [server-end mirror-cursor]} chan]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/a 64)))))
    ;; Drive the mirror so the device executes cmd1 and writes the transport ack,
    ;; then step the link so the client receives and drains the transport ack
    ;; WITHOUT polling device facts.
    (dotimes [_ 4]
      (swap! mirror-cursor
             #(wgpu-remote/serve-step! server (:reader server-end) % (:writer server-end))))
    (wgpu-remote/step-link! client 0)
    (is (= 1 (:in-flight (wgpu-remote/device-accounting server))))
    (is (empty? (:in-flight @(:state client))))
    (is (empty? (:device-pending @(:state client))))
    (testing "Client refuses a second submission in the window after transport ack and before poll-facts!"
      (let [mid-window (wgpu-remote/submit! client (buffer-put-cmd 1 2 :buf/b 64))]
        (is (= :capability-refused (refusal mid-window)))
        (is (contains? (violation-kinds mid-window) :max-in-flight))))
    (testing "Client still refuses after pump! observes :dispatched/:submitted without :completed"
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
        (is (some #(= :dao.nao.wgpu/dispatched (:dao.nao.wgpu/event %)) facts))
        (is (not-any? #(= :dao.nao.wgpu/completed (:dao.nao.wgpu/event %)) facts)))
      (let [after-facts (wgpu-remote/submit! client (buffer-put-cmd 1 3 :buf/c 64))]
        (is (= :capability-refused (refusal after-facts)))
        (is (contains? (violation-kinds after-facts) :max-in-flight))))
    (wgpu-remote/close-client! client)))


(deftest duplicate-acknowledgement-retires-pending-submissions
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-in-flight 1}}})
        cmd1 (buffer-put-cmd 1 1 :buf/a 64)
        cmd2 (buffer-put-cmd 1 2 :buf/b 64)]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client cmd1))))
    (wgpu-remote/pump! server client chan)
    (is (= 0 (:in-flight (wgpu-remote/device-accounting server))))
    (is (empty? (:pending-submissions @(:state client))))
    (testing "Replaying a completed request does not leak :pending-submissions or block fresh work"
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client cmd1))))
      (wgpu-remote/pump! server client chan)
      (is (= 0 (:in-flight (wgpu-remote/device-accounting server))))
      (is (empty? (:in-flight @(:state client))))
      (is (empty? (:pending-submissions @(:state client))))
      (is (empty? (:device-pending @(:state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client cmd2))))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
        (is (some #(and (= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                        (= [2 0] (:dao.nao.wgpu/request %)))
                  facts)))
      (is (= 2 (:resources (wgpu-remote/device-accounting server)))))
    (wgpu-remote/close-client! client)))


(deftest requestless-submissions-reconcile-client-residency
  (testing "Requestless put and release leave zero phantom client residency"
    (let [{:keys [server client chan]}
          (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-resources 1}}})
          put-a (dissoc (buffer-put-cmd 1 1 :buf/a 64) :dao.nao.wgpu/request)
          put-b (dissoc (buffer-put-cmd 1 2 :buf/b 64) :dao.nao.wgpu/request)]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client put-a))))
      (wgpu-remote/pump! server client chan)
      (is (= 1 (:resources (wgpu-remote/device-accounting server))))
      (is (= :capability-refused (refusal (wgpu-remote/submit! client put-b))))
      (let [gen (get-in (wgpu-remote/device-handles server) [:resources :buf/a :dao.nao.wgpu/generation])
            rel-a (dissoc (buffer-release-cmd 1 3 :buf/a gen 1) :dao.nao.wgpu/request)]
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client rel-a))))
        (wgpu-remote/pump! server client chan)
        (is (= 0 (:resources (wgpu-remote/device-accounting server))))
        (is (empty? (:bound-resources @(:state client))))
        ;; Fresh requestless put now succeeds because release reconciled client residency
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client put-b))))
        (wgpu-remote/pump! server client chan)
        (is (= 1 (:resources (wgpu-remote/device-accounting server)))))
      (wgpu-remote/close-client! client)))
  (testing "Requestless put validation failure rolls back client residency cleanly"
    (let [{:keys [server client chan]}
          (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-resources 1}}
                       :submit-policy {:default {:submit :validation-failed}}})
          put-a (dissoc (buffer-put-cmd 1 1 :buf/a 64) :dao.nao.wgpu/request)
          put-b (dissoc (buffer-put-cmd 1 2 :buf/b 64) :dao.nao.wgpu/request)]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client put-a))))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
        (is (some #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) facts)))
      (is (= 0 (:resources (wgpu-remote/device-accounting server))))
      (is (empty? (:bound-resources @(:state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client put-b))))
      (wgpu-remote/close-client! client)))
  (testing "Requestless put execution rejection rolls back client residency cleanly"
    (let [{:keys [server client chan]}
          (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-resources 1}}
                       :submit-policy {:default {:submit :reject}}})
          put-a (dissoc (buffer-put-cmd 1 1 :buf/a 64) :dao.nao.wgpu/request)
          put-b (dissoc (buffer-put-cmd 1 2 :buf/b 64) :dao.nao.wgpu/request)]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client put-a))))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
        (is (some #(= :dao.nao.wgpu/execution-failed (:dao.nao.wgpu/event %)) facts)))
      (is (= 0 (:resources (wgpu-remote/device-accounting server))))
      (is (empty? (:bound-resources @(:state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client put-b))))
      (wgpu-remote/close-client! client)))
  (testing "Pipelined requestless release followed by fresh put of same ID preserves client residency"
    (let [{:keys [server client chan]}
          (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-resources 1}}})
          put-a (dissoc (buffer-put-cmd 1 1 :buf/a 64) :dao.nao.wgpu/request)
          put-b (dissoc (buffer-put-cmd 1 2 :buf/b 64) :dao.nao.wgpu/request)]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client put-a))))
      (wgpu-remote/pump! server client chan)
      (is (= 1 (:resources (wgpu-remote/device-accounting server))))
      (is (= #{:buf/a} (:bound-resources @(:state client))))
      (let [gen (get-in (wgpu-remote/device-handles server) [:resources :buf/a :dao.nao.wgpu/generation])
            rel-a (dissoc (buffer-release-cmd 1 3 :buf/a gen 1) :dao.nao.wgpu/request)]
        ;; Pipeline release and fresh put of the same logical ID before pumping.
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client rel-a))))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client put-a))))
        (wgpu-remote/pump! server client chan)
        (is (= 1 (:resources (wgpu-remote/device-accounting server))))
        (is (= #{:buf/a} (:bound-resources @(:state client))))
        (is (empty? (:pending-resource-ops @(:state client))))
        ;; Under :max-resources 1, client must still refuse a distinct resource.
        (let [refused (wgpu-remote/submit! client put-b)]
          (is (= :capability-refused (refusal refused)))
          (is (= #{:max-resources} (violation-kinds refused)))))
      (wgpu-remote/close-client! client))))


(deftest cross-epoch-request-id-reuse-preserves-active-epoch-residency
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-resources 1}}})]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= 2 (wgpu-remote/reconnect! server)))
    (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
    (wgpu-remote/pump! server client chan)
    ;; Pipeline a stale epoch-1 submission sharing request [1 0] ahead of a valid
    ;; epoch-2 resource put with request [1 0].
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :a 64)))))
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 1 :a 64)))))
    (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
      (is (some #(and (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                      (= :stale-epoch (:dao.nao.wgpu/reason %))
                      (= [1 0] (:dao.nao.wgpu/request %)))
                facts))
      (is (some #(and (= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                      (= 2 (:dao.nao.wgpu/epoch %))
                      (= [1 0] (:dao.nao.wgpu/request %)))
                facts)))
    (is (= #{:a} (set (keys (:resources (wgpu-remote/device-handles server))))))
    (is (= 1 (:resources (wgpu-remote/device-accounting server))))
    (is (= #{:a} (:settled-resources @(:state client))))
    (is (= #{:a} (:bound-resources @(:state client))))
    (is (empty? (:pending-resource-ops @(:state client))))
    (let [refused (wgpu-remote/submit! client (buffer-put-cmd 2 2 :b 64))]
      (is (= :capability-refused (refusal refused)))
      (is (= #{:max-resources} (violation-kinds refused))))
    (wgpu-remote/close-client! client)))


(deftest conflicting-duplicate-refusal-preserves-outstanding-device-pending
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-in-flight 2}}
                     :submit-policy {:complete? false}})]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    ;; First outstanding submission [1 0] is dispatched and remains pending on device.
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/a 64)))))
    (wgpu-remote/pump! server client chan)
    (is (= 1 (:in-flight (wgpu-remote/device-accounting server))))
    (is (= #{[1 0]} (set (vals (:device-pending @(:state client))))))
    ;; Conflicting duplicate reusing [1 0] is refused by device validation; the
    ;; already-dispatched [1 0] must stay in :device-pending.
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/conflict 128)))))
    (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
      (is (some #(and (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                      (= :validation (:dao.nao.wgpu/reason %))
                      (= [1 0] (:dao.nao.wgpu/request %)))
                facts)))
    (is (= 1 (:in-flight (wgpu-remote/device-accounting server))))
    (is (= #{[1 0]} (set (vals (:device-pending @(:state client))))))
    ;; Second outstanding submission [2 0] fills :max-in-flight 2.
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 2 :buf/b 64)))))
    (wgpu-remote/pump! server client chan)
    (is (= 2 (:in-flight (wgpu-remote/device-accounting server))))
    (is (= #{[1 0] [2 0]} (set (vals (:device-pending @(:state client))))))
    ;; Third outstanding submission [3 0] must be refused on the client.
    (let [client-refusal (wgpu-remote/submit! client (buffer-put-cmd 1 3 :buf/c 64))
          device-refusal (stream/append! (get-in server [:streams :cmds]) (buffer-put-cmd 1 3 :buf/c 64))]
      (is (= :capability-refused (refusal client-refusal)))
      (is (= #{:max-in-flight} (violation-kinds client-refusal)))
      (is (= :capability-refused (refusal device-refusal)))
      (is (= #{:max-in-flight} (violation-kinds device-refusal))))
    (wgpu-remote/close-client! client)))


(deftest negotiated-features-are-accepted-bilaterally
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/features #{:texture-compression-bc :shader-f16}
                                    :dao.nao.wgpu/surface-slots #{:main}}
                     :mock-options {:surfaces {:main {:backings 2 :milestone :handoff}}}})]
    (is (= :negotiated
           (:dao.nao.wgpu.remote/status
             (wgpu-remote/negotiate! server client chan
                                     {:dao.nao.wgpu/features #{:texture-compression-bc :shader-f16}
                                      :dao.nao.wgpu/surface-slots #{:main}}))))
    (testing "Negotiated :texture-compression-bc is accepted on both client and device"
      (is (= :dao.stream/ok
             (:dao.stream/outcome (wgpu-remote/submit! client (texture-put-cmd 1 1 :tex/bc :bc1-rgba-unorm)))))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
        (is (some #(and (= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                        (= [1 0] (:dao.nao.wgpu/request %)))
                  facts))))
    (testing "Negotiated :shader-f16 is accepted on both client and device"
      (doseq [cmd [(buffer-put-cmd 1 2 :buf/u 64)
                   (program-cmd 1 3 :prog/tri)
                   (surface-configure-cmd 1 4 :main 1)]]
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client cmd)))))
      (wgpu-remote/pump! server client chan)
      (let [buf-gen (get-in (wgpu-remote/device-handles server) [:resources :buf/u :dao.nao.wgpu/generation])]
        (is (= :dao.stream/ok
               (:dao.stream/outcome
                 (wgpu-remote/submit! client
                                      (assoc-in (render-pass-cmd 1 5 :prog/tri :buf/u buf-gen 1 :main 1 :attempt/f16)
                                                [:dao.nao.wgpu/steps 0 :ops 0 :constants]
                                                {"halves" {:type :f16 :value 1.0}}))))))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
        (is (some #(and (= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                        (= [5 0] (:dao.nao.wgpu/request %)))
                  facts))))
    (wgpu-remote/close-client! client)))


(deftest physical-identifiers-are-never-logical-ids
  (let [{:keys [server client chan]} (setup-pair)]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (doseq [cmd [(buffer-put-cmd 1 1 :buf/a 256)
                 (program-cmd 1 2 :prog/tri)
                 (buffer-put-cmd 1 3 :buf/temporary 256)]]
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client cmd)))))
    (wgpu-remote/pump! server client chan)
    (let [handles (wgpu-remote/device-handles server)
          buffer-handle (get-in handles [:resources :buf/a])
          program-handle (get-in handles [:programs :prog/tri])
          released-handle (get-in handles [:resources :buf/temporary])
          pid :dao.nao.wgpu/physical-id
          buffer-pid (pid buffer-handle)
          program-pid (pid program-handle)
          released-pid (pid released-handle)
          submit-refusal (fn [cmd]
                           (let [r (wgpu-remote/submit! client cmd)]
                             (is (= :cross-epoch-handle (:dao.nao.wgpu/reason r)) (pr-str cmd))
                             r))
          ingress-refusal (fn [cmd]
                            (stream/append! (get-in server [:streams :cmds]) cmd))
          recognized? (fn [result]
                        (boolean (some #(and (= :prior-physical-id (:kind %))
                                             (= 1 (:handle-epoch %)))
                                       (violations result))))]
      (testing "Physical identifiers are distinguishable from logical IDs"
        (is (true? (:dao.nao.wgpu/physical-handle? buffer-handle)))
        (is (= wgpu-remote/physical-handle-tag (first buffer-pid)))
        (is (= wgpu-remote/physical-handle-tag (first program-pid)))
        (is (not= buffer-pid program-pid)))
      (testing "A physical identifier is no logical ID in its own epoch either"
        (submit-refusal (buffer-put-cmd 1 4 buffer-handle 256))
        (submit-refusal (buffer-put-cmd 1 5 buffer-pid 256)))
      ;; The temporary resource leaves the device before the epoch advances, so
      ;; only the device's retained ledger can still recognize its identifier.
      (is (= :dao.stream/ok
             (:dao.stream/outcome
               (wgpu-remote/submit! client
                                    (buffer-release-cmd 1 6 :buf/temporary
                                                        (:dao.nao.wgpu/generation released-handle) 1)))))
      (is (some? (get-in (wgpu-remote/device-handles server) [:resources :buf/temporary]))
          "the release is not executed until the device is pumped")
      (is (pos? (count (filter #(and (= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                                     (= [6 0] (:dao.nao.wgpu/request %)))
                               (:facts (wgpu-remote/pump! server client chan))))))
      (is (nil? (get-in (wgpu-remote/device-handles server) [:resources :buf/temporary])))
      (is (= 2 (wgpu-remote/reconnect! server)))
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (testing "Epoch-1 physical identifiers are refused as epoch-2 logical IDs by the client"
        (let [results
              (mapv submit-refusal
                    [(buffer-put-cmd 2 1 buffer-handle 256)
                     (buffer-put-cmd 2 2 buffer-pid 256)
                     (program-cmd 2 3 program-pid)
                     (assoc (program-cmd 2 4 :prog/other) :dao.nao.wgpu/handle program-handle)
                     (readback-cmd 2 5 buffer-pid 1 1 4)
                     (render-pass-cmd 2 6 program-pid buffer-pid 1 1 :main 1 :attempt/pid)
                     ;; Its tail cut off, a physical-ID vector still leads with the reserved tag.
                     (buffer-put-cmd 2 7 (pop buffer-pid) 256)
                     ;; A handle record stripped to its logical fields still carries a handle key.
                     (buffer-put-cmd 2 8 (dissoc buffer-handle :dao.nao.wgpu/physical-handle?
                                                 :dao.nao.wgpu/handle-epoch :dao.nao.wgpu/physical-id)
                                     256)
                     (buffer-put-cmd 2 9 released-pid 256)])]
          (is (every? #(true? (some :prior-epoch? (violations %))) results))))
      (testing "The executing device refuses them on its own ingress and still recognizes the ones it minted"
        (let [results
              (mapv ingress-refusal
                    [(buffer-put-cmd 2 11 buffer-pid 256)
                     (program-cmd 2 12 program-pid)
                     (buffer-put-cmd 2 13 (pop buffer-pid) 256)
                     (buffer-put-cmd 2 14 released-pid 256)
                     (readback-cmd 2 15 released-pid 1 1 4)
                     (render-pass-cmd 2 16 program-pid buffer-pid 1 1 :main 1 :attempt/pid)])]
          (is (every? #(= :cross-epoch-handle (:dao.nao.wgpu/reason %)) results))
          ;; A mangled identifier is still refused as a tagged vector, though it
          ;; is no longer one the device minted.
          (is (= [true true false true true true] (mapv recognized? results)))))
      (testing "Nothing minted from a physical identifier reached the device"
        (wgpu-remote/pump! server client chan)
        (is (= {:resources {} :programs {} :surfaces {}} (wgpu-remote/device-handles server)))
        (is (= 0 (:resources (wgpu-remote/device-accounting server)))))
      (testing "Fresh logical re-binding by the original logical IDs is admitted"
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 21 :buf/a 256)))))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (program-cmd 2 22 :prog/tri)))))
        (is (= 2 (count (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                                (:facts (wgpu-remote/pump! server client chan))))))
        (is (= 2 (get-in (wgpu-remote/device-handles server) [:resources :buf/a :dao.nao.wgpu/handle-epoch])))
        (is (= 2 (get-in (wgpu-remote/device-handles server) [:programs :prog/tri :dao.nao.wgpu/handle-epoch])))))
    (wgpu-remote/close-client! client)))


(deftest lost-and-newer-ready-facts-void-the-negotiation
  (let [{:keys [server client chan]} (setup-pair)]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= 1 (:device-epoch (wgpu-remote/client-state client))))

    (testing "A request-scoped :lost reports that request and leaves the session alone"
      (stream/append! (get-in server [:streams :facts])
                      {:dao.nao.wgpu/device (:device server)
                       :dao.nao.wgpu/epoch 1
                       :dao.nao.wgpu/request [99 0]
                       :dao.nao.wgpu/event :dao.nao.wgpu/lost
                       :dao.nao.wgpu/reason :validation})
      (wgpu-remote/pump! server client chan)
      (is (= :negotiated (:status (wgpu-remote/client-state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client)))))

    (testing "Observing the device reconnect voids the stale negotiation"
      (is (= 2 (wgpu-remote/reconnect! server)))
      (wgpu-remote/pump! server client chan)
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= {:dao.nao.wgpu/epoch 1 :dao.nao.wgpu/reason :lost :dao.nao.wgpu/cause :reconnect}
             (:lost (wgpu-remote/client-state client))))
      (is (= 2 (:device-epoch (wgpu-remote/client-state client))))
      (is (= 2 (get-in (wgpu-remote/client-state client) [:advertised :dao.nao.wgpu/epoch])))
      (is (nil? (:contract (wgpu-remote/client-state client))))
      (let [compile (wgpu-remote/admit-compile! client)]
        (is (= :not-negotiated (refusal compile)))
        (is (= {:dao.nao.wgpu/epoch 1 :dao.nao.wgpu/reason :lost
                :dao.nao.wgpu/cause :reconnect :dao.nao.wgpu/device-epoch 2}
               (:dao.nao.wgpu/detail compile))))
      (is (= :not-negotiated (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/stale 256))))))

    (testing "A fresh handshake re-establishes the session at the device's epoch"
      (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
      (is (= :negotiated (:status (wgpu-remote/client-state client))))
      (is (nil? (:lost (wgpu-remote/client-state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client))))
      (wgpu-remote/pump! server client chan)
      (is (= :negotiated (:status (wgpu-remote/client-state client)))))

    (testing "A :ready for a newer epoch voids the negotiation even without a :lost"
      (stream/append! (get-in server [:streams :facts])
                      {:dao.nao.wgpu/device (:device server)
                       :dao.nao.wgpu/epoch 3
                       :dao.nao.wgpu/event :dao.nao.wgpu/ready
                       :dao.nao.wgpu/limits {}
                       :dao.nao.wgpu/features #{}})
      (wgpu-remote/pump! server client chan)
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= :epoch-advanced (:dao.nao.wgpu/reason (:lost (wgpu-remote/client-state client)))))
      (is (= 3 (:device-epoch (wgpu-remote/client-state client))))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client)))))
    (wgpu-remote/close-client! client)))


(deftest facts-gaps-freeze-the-epoch-for-reconciliation
  (let [{:keys [server client chan]} (setup-pair {:facts-capacity 6})]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= [:dao.nao.wgpu/ready]
           (mapv :dao.nao.wgpu/event (:facts (wgpu-remote/pump! server client chan)))))
    (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
    ;; Fifteen device facts into a six-fact ring: the client's cursor falls behind.
    (doseq [i (range 1 6)]
      (is (= :dao.stream/ok
             (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 i (keyword (str "buf/" i)) 256))))))
    (is (< (count (:facts (wgpu-remote/pump! server client chan))) 15))
    (let [gaps (:facts-gaps (wgpu-remote/client-state client))]
      (is (= 1 (count gaps)))
      (is (= :facts-gap (:reason (first gaps))))
      (is (= 1 (:dao.nao.wgpu/epoch (first gaps))))
      (is (not= (:from-cursor (first gaps)) (:resume-cursor (first gaps)))))
    (is (= {1 #{:facts-gap}} (:uncertain-epochs (wgpu-remote/client-state client))))
    (is (true? (:uncertain-epoch? (wgpu-remote/client-state client))))
    (testing "Submissions freeze until the device advances the epoch"
      (let [compile (wgpu-remote/admit-compile! client)]
        (is (= :uncertain-submission-no-retry (refusal compile)))
        (is (contains? (get-in compile [:dao.nao.wgpu/detail :uncertain-epochs 1]) :facts-gap)))
      (is (= :uncertain-submission-no-retry
             (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 7 :buf/after-gap 256)))))
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (true? (:uncertain-epoch? (wgpu-remote/client-state client)))))
    (testing "A strictly newer epoch recovers; the gap record stays as evidence"
      (is (= 2 (wgpu-remote/reconnect! server)))
      (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= {} (:uncertain-epochs (wgpu-remote/client-state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client))))
      (is (= 1 (count (:facts-gaps (wgpu-remote/client-state client))))))
    (wgpu-remote/close-client! client)))


(deftest submit-policy-is-declarative-evidence-data
  (let [opened? (fn [policy]
                  (rejected? #(wgpu-remote/open-device {:submit-policy policy})))
        reconnected? (fn [policy]
                       (rejected? (fn []
                                    (wgpu-remote/reconnect! (wgpu-remote/open-device) {:submit-policy policy}))))]
    (testing "Function-valued policies are refused at composition, on either side"
      (is (true? (opened? (fn [_cmd] {:submit :unknown}))))
      (is (true? (opened? {:submit (fn [_cmd] :unknown)})))
      (is (true? (opened? {:default {:complete? (fn [_cmd] false)}})))
      (is (true? (opened? {:by-op {:dao.nao.wgpu/pass {:submit (fn [_cmd] :unknown)}}})))
      (is (true? (reconnected? (fn [_cmd] {})))))
    (testing "Malformed selectors are refused rather than failing inside execution"
      (is (true? (opened? {:by-op {:dao.nao.wgpu/pass :junk}})))
      (is (true? (opened? {:by-request {[1 0] :junk}})))
      (is (true? (opened? {:default :junk})))
      (is (true? (opened? [:not :a :map]))))
    (testing "Declarative data is accepted and interpreted, never executed"
      (is (false? (opened? nil)))
      (is (false? (opened? {:submit :unknown})))
      (is (false? (opened? {:default {:submit :accept}
                            :by-op {:dao.nao.wgpu/pass {:submit :unknown}}})))
      (let [{:keys [server client chan]}
            (setup-pair {:submit-policy {:default {:submit :unknown}
                                         :by-request {[1 0] {:submit :accept}}}})]
        (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
        (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/accepted 256))
        (is (pos? (count (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                                 (:facts (wgpu-remote/pump! server client chan))))))
        (wgpu-remote/submit! client (buffer-put-cmd 1 2 :buf/uncertain 256))
        (is (pos? (count (filter #(= :dao.nao.wgpu/acceptance-unknown (:dao.nao.wgpu/event %))
                                 (:facts (wgpu-remote/pump! server client chan))))))
        (is (true? (:uncertain-epoch? (wgpu-remote/client-state client))))
        (wgpu-remote/close-client! client)))))


(def ^:private malformed-commands
  "Commands outside the canonical grammar, in the shapes a peer could send."
  [5 "x" nil
   {:dao.nao.wgpu/op :dao.nao.wgpu/nope :dao.nao.wgpu/epoch 1}
   {:dao.nao.wgpu/op 7 :dao.nao.wgpu/epoch 1}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/steps 5}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/steps "abc"}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/steps [5]}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
    :dao.nao.wgpu/steps [{:kind :render :ops 5}]}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
    :dao.nao.wgpu/steps [{:kind :render :ops [{:bind {5 {:resource :buf/a}} :constants 7}]}]}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
    :dao.nao.wgpu/steps [{:kind :render :ops [{:vertices 5 :index 5}]}]}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
    :dao.nao.wgpu/steps [{:kind :render :colors 5}]}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/surface 5}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/uploads 5}
   {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/uploads [5]}
   {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/bindings 5}
   {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/bindings [[5 :uniform #{} {}]]}
   {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/action :put
    :dao.nao.wgpu/kind :texture :dao.nao.wgpu/extent ["a" "b"]}
   {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/action :put
    :dao.nao.wgpu/kind :buffer :dao.nao.wgpu/size "x"}
   {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/action :patch
    :dao.nao.wgpu/kind :buffer :dao.nao.wgpu/offset [0 0] :dao.nao.wgpu/data 5}
   {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/slot [1 2]}
   {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/source 5}])


(defn- outcome-of
  "The :dao.stream/outcome of calling `f`, or :threw when it raises."
  [f]
  (try
    (:dao.stream/outcome (f))
    (catch #?(:cljd Object :cljs :default :default Exception) _
      :threw)))


(deftest malformed-commands-are-answered-with-a-typed-outcome
  (let [{:keys [server client chan]} (setup-pair)]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (testing "The executing device refuses each one on its ingress; nothing executes"
      (doseq [cmd malformed-commands]
        ;; A malformed value is invalid; a well-formed command the contract does
        ;; not cover is refused. Neither is executed, and neither raises.
        (is (contains? #{:dao.stream/invalid-value :dao.stream/refused}
                       (outcome-of #(stream/append! (get-in server [:streams :cmds]) cmd)))
            (pr-str cmd)))
      (is (= {:resources 0 :surfaces 0 :in-flight 0}
             (select-keys (wgpu-remote/device-accounting server) [:resources :surfaces :in-flight]))))
    (testing "The client rejects non-maps immediately and hands malformed maps to the device without raising"
      (doseq [cmd malformed-commands]
        (if (map? cmd)
          (is (contains? #{:dao.stream/ok :dao.stream/refused}
                         (outcome-of #(wgpu-remote/submit! client cmd)))
              (pr-str cmd))
          (is (= :dao.stream/invalid-value
                 (outcome-of #(wgpu-remote/submit! client cmd)))
              (pr-str cmd))))
      (wgpu-remote/pump! server client chan)
      (is (= :negotiated (:status (wgpu-remote/client-state client))))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (empty? (:in-flight @(:state client))))
      (is (empty? (:pending-submissions @(:state client))))
      (is (empty? (:pending-resource-ops @(:state client))))
      (is (= {:resources {} :programs {} :surfaces {}} (wgpu-remote/device-handles server))))
    (wgpu-remote/close-client! client))
  (testing "Non-map submission is rejected before in-flight registration so channel expiry never throws"
    (let [{:keys [server client chan]}
          (setup-pair {:remote-opts {:dao.stream.remote/give-up-after 50}})]
      (wgpu-remote/step-link! client 0)
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/invalid-value (:dao.stream/outcome (wgpu-remote/submit! client 42))))
      (is (true? (:dao.stream.remote/channel-gone? (wgpu-remote/step-link! client 100))))
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= :transport-disconnected (get-in (wgpu-remote/client-state client) [:lost :dao.nao.wgpu/reason])))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (empty? (:in-flight @(:state client))))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (wgpu-remote/close-client! client))))


(deftest local-mock-and-remote-golden-agreement
  (let [device-id "golden-device-1"
        mock-opts {:device device-id
                   :surfaces {:main {:backings 2 :milestone :handoff}}}
        commands [(buffer-put-cmd 1 1 :buf/u 256)
                  (buffer-patch-cmd 1 2 :buf/u 1 1 2)
                  (program-cmd 1 3 :prog/main)
                  (surface-configure-cmd 1 4 :main 1)
                  (render-pass-cmd 1 5 :prog/main :buf/u 1 2 :main 1 :attempt/a42)
                  (readback-cmd 1 6 :buf/u 1 2 16)]
        ;; Local leg: pure dao.nao.wgpu.mock/replay
        local-result (mock/replay (mock/open 1 mock-opts) commands)
        local-facts (into [] (mapcat :facts) (:trace local-result))
        ;; Remote leg: exact same canonical commands over dao.stream.remote
        {:keys [server client chan]}
        (setup-pair {:device device-id :mock-options mock-opts})
        _ (is (= :negotiated
                 (:dao.nao.wgpu.remote/status
                   (wgpu-remote/negotiate! server client chan {:dao.nao.wgpu/surface-slots #{:main}}))))
        ;; Drain initial :dao.nao.wgpu/ready fact
        initial-facts (:facts (wgpu-remote/pump! server client chan))
        _ (is (= [:dao.nao.wgpu/ready] (mapv :dao.nao.wgpu/event initial-facts)))
        ;; Submit the exact same canonical commands over dao.stream.remote
        remote-facts (reduce
                       (fn [acc cmd]
                         (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client cmd))))
                         (into acc (:facts (wgpu-remote/pump! server client chan))))
                       []
                       commands)
        remote-accounting (wgpu-remote/device-accounting server)]
    (is (= local-facts remote-facts))
    (is (= (:accounting local-result) remote-accounting))
    (is (some #(= :dao.nao.wgpu/presented (:dao.nao.wgpu/event %)) remote-facts))
    (is (some #(= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %)) remote-facts))
    (wgpu-remote/close-client! client)))


(deftest idle-transport-loss-voids-negotiation-and-refuses-gates
  (testing "Idle channel expiry on pending poll-facts! transitions session to :lost and refuses gates"
    (let [{:keys [server client chan]}
          (setup-pair {:remote-opts {:dao.stream.remote/give-up-after 50}})]
      (wgpu-remote/step-link! client 0)
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      ;; poll-facts! reads :ready and leaves a :dao.stream/next request outstanding
      ;; (nothing is in :in-flight).
      (wgpu-remote/poll-facts! client)
      (is (empty? (:in-flight @(:state client))))
      (let [step-res (wgpu-remote/step-link! client 100)]
        (is (true? (:dao.stream.remote/channel-gone? step-res))))
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= :transport-disconnected (get-in (wgpu-remote/client-state client) [:lost :dao.nao.wgpu/reason])))
      (is (false? (:uncertain-epoch? (wgpu-remote/client-state client))))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (is (= :not-negotiated (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/dead 64)))))
      ;; Rebinding to a fresh channel and renegotiating restores the session
      (let [chan2 (wgpu-remote/make-channel 256)]
        (wgpu-remote/rebind-channel! client (:channel chan2) (:client-end chan2))
        (wgpu-remote/step-link! client 200)
        (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan2 {}))))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client))))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/live 64)))))
        (wgpu-remote/pump! server client chan2)
        (is (= 1 (:resources (wgpu-remote/device-accounting server)))))
      (wgpu-remote/close-client! client)))

  (testing "Events ring gap with nothing in flight voids negotiation as :transport-disconnected"
    (let [{:keys [server client chan]} (setup-pair)]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (let [events-ring (:events-ring @(:state client))]
        (dotimes [i 140]
          (stream/append! events-ring {:dao.stream.remote/event :synthetic :i i})))
      (wgpu-remote/drain-events! client)
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= :events-gap (get-in (wgpu-remote/client-state client) [:lost :dao.nao.wgpu/cause])))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (is (= :not-negotiated (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/after-gap 64)))))
      (wgpu-remote/close-client! client)))

  (testing "Reader :end/:closed and non-retryable :transport-error void negotiation when nothing is in flight"
    (let [{:keys [server client chan]} (setup-pair)]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (wgpu-remote/pump! server client chan)
      (stream/close! (:facts @(:state client)))
      (wgpu-remote/poll-facts! client)
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (is (= :not-negotiated (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/closed-facts 64)))))
      (wgpu-remote/close-client! client))
    (let [{:keys [server client chan]} (setup-pair)]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (stream/close! (:control-replies @(:state client)))
      (let [ng (wgpu-remote/poll-negotiation! client)]
        (is (contains? #{:dao.stream/end :dao.stream/closed} (:dao.stream/outcome ng))))
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (is (= :not-negotiated (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/closed-replies 64)))))
      (wgpu-remote/close-client! client))
    (let [{:keys [server client chan]} (setup-pair)
          err-reader (reify
                       stream/IDaoStreamReader
                       (cursor [_ _] {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor 0})

                       (next
                         [_ _]
                         {:dao.stream/outcome :dao.stream/transport-error
                          :dao.stream.remote/reason :synthetic-link-drop})


                       stream/IDaoStreamClosable

                       (close! [_] {:dao.stream/outcome :dao.stream/ok}))]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (swap! (:state client) assoc :facts err-reader :facts-cursor nil)
      (wgpu-remote/poll-facts! client)
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= :synthetic-link-drop (get-in (wgpu-remote/client-state client) [:lost :dao.nao.wgpu/cause])))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (is (= :not-negotiated (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/err 64)))))
      (wgpu-remote/close-client! client))))


(deftest command-queued-across-reconnect-does-not-leak-in-flight
  (testing "A queued epoch-1 command refused :not-negotiated across reconnect leaves zero :in-flight"
    (let [{:keys [server client chan]}
          (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-in-flight 1}}})]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      ;; Queue an epoch-1 command without pumping the server before reconnect
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/queued 64)))))
      (is (= 2 (wgpu-remote/reconnect! server)))
      (let [neg2 (wgpu-remote/negotiate! server client chan {})]
        (is (= :negotiated (:dao.nao.wgpu.remote/status neg2)))
        (is (= 2 (:dao.nao.wgpu/epoch neg2))))
      (is (empty? (:in-flight @(:state client))))
      ;; Even before pump!, epoch-2 submission is admitted under :max-in-flight 1
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/e2-immediate 64)))))
      (wgpu-remote/pump! server client chan)
      (is (empty? (:in-flight @(:state client))))
      (is (empty? (:pending-submissions @(:state client))))
      (is (empty? (:pending-resource-ops @(:state client))))
      (is (= 1 (:resources (wgpu-remote/device-accounting server))))
      (wgpu-remote/close-client! client)))

  (testing "Pumping after reconnect also clears queued epoch-1 :in-flight and permits epoch-2 work"
    (let [{:keys [server client chan]}
          (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-in-flight 1}}})]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/queued 64)))))
      (is (= 2 (wgpu-remote/reconnect! server)))
      (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan {}))))
      (wgpu-remote/pump! server client chan)
      (is (empty? (:in-flight @(:state client))))
      (is (empty? (:pending-submissions @(:state client))))
      (is (empty? (:pending-resource-ops @(:state client))))
      (is (empty? (:bound-resources @(:state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/e2-after-pump 64)))))
      (wgpu-remote/pump! server client chan)
      (is (= 1 (:resources (wgpu-remote/device-accounting server))))
      (wgpu-remote/close-client! client))))


(deftest non-u32-explicit-epoch-does-not-leak-reservation-or-residency
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-in-flight 1
                                                          :max-resources 1}}})]
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (wgpu-remote/pump! server client chan)
    (doseq [bad-cmd [(assoc (buffer-put-cmd 1 1 :buf/nil-epoch 64) :dao.nao.wgpu/epoch nil)
                     (assoc (buffer-put-cmd 1 2 :buf/zero-epoch 64) :dao.nao.wgpu/epoch 0)
                     (assoc (buffer-put-cmd 1 3 :buf/str-epoch 64) :dao.nao.wgpu/epoch "bad")
                     (assoc (buffer-put-cmd 1 4 :buf/neg-epoch 64) :dao.nao.wgpu/epoch -1)
                     (dissoc (assoc (buffer-put-cmd 1 5 :buf/omitted-req 64) :dao.nao.wgpu/epoch nil)
                             :dao.nao.wgpu/request)
                     (assoc (buffer-put-cmd 1 6 :buf/nil-both 64)
                            :dao.nao.wgpu/epoch nil
                            :dao.nao.wgpu/request nil)]]
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client bad-cmd))) (pr-str bad-cmd))
      (let [{:keys [facts]} (wgpu-remote/pump! server client chan)]
        (is (some #(and (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                        (= :stale-epoch (:dao.nao.wgpu/reason %)))
                  facts)
            (pr-str bad-cmd)))
      (is (empty? (:in-flight @(:state client))) (pr-str bad-cmd))
      (is (empty? (:pending-submissions @(:state client))) (pr-str bad-cmd))
      (is (empty? (:pending-resource-ops @(:state client))) (pr-str bad-cmd))
      (is (empty? (:bound-resources @(:state client))) (pr-str bad-cmd)))
    ;; A valid epoch-1 resource put still succeeds under :max-in-flight 1 and :max-resources 1
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 10 :buf/valid 64)))))
    (wgpu-remote/pump! server client chan)
    (is (= 1 (:resources (wgpu-remote/device-accounting server))))
    (is (= #{:buf/valid} (:bound-resources @(:state client))))
    (wgpu-remote/close-client! client)))


(deftest same-epoch-transport-recovery-preserves-residency
  (let [{:keys [server client chan]}
        (setup-pair {:capabilities {:dao.nao.wgpu/limits {:max-resources 1}}
                     :remote-opts {:dao.stream.remote/give-up-after 50}})]
    (wgpu-remote/step-link! client 0)
    (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
    (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/resident 64)))))
    (wgpu-remote/pump! server client chan)
    (is (= 1 (:resources (wgpu-remote/device-accounting server))))
    (is (= #{:buf/resident} (:settled-resources @(:state client))))
    (is (= #{:buf/resident} (:bound-resources @(:state client))))

    ;; Idle transport loss voids negotiation, then client rebinds and renegotiates the same epoch.
    (is (true? (:dao.stream.remote/channel-gone? (wgpu-remote/step-link! client 100))))
    (is (= :lost (:status (wgpu-remote/client-state client))))
    (let [chan2 (wgpu-remote/make-channel 256)]
      (wgpu-remote/rebind-channel! client (:channel chan2) (:client-end chan2))
      (wgpu-remote/step-link! client 200)
      (let [ng (wgpu-remote/negotiate! server client chan2 {})]
        (is (= :negotiated (:dao.nao.wgpu.remote/status ng)))
        (is (= 1 (:dao.nao.wgpu/epoch ng))))
      (is (= #{:buf/resident} (:settled-resources @(:state client))))
      (is (= #{:buf/resident} (:bound-resources @(:state client))))
      ;; Client and device agree bilaterally under :max-resources 1: a second resource is refused.
      (let [client-refusal (wgpu-remote/submit! client (buffer-put-cmd 1 2 :buf/second 64))
            reqless-refusal (wgpu-remote/submit!
                              client
                              (dissoc (buffer-put-cmd 1 2 :buf/second 64) :dao.nao.wgpu/request))
            device-refusal (stream/append! (get-in server [:streams :cmds])
                                           (buffer-put-cmd 1 3 :buf/second 64))]
        (is (= :capability-refused (refusal client-refusal)))
        (is (= #{:max-resources} (violation-kinds client-refusal)))
        (is (= :capability-refused (refusal reqless-refusal)))
        (is (= #{:max-resources} (violation-kinds reqless-refusal)))
        (is (= :capability-refused (refusal device-refusal)))
        (is (= #{:max-resources} (violation-kinds device-refusal))))
      (is (= 1 (:resources (wgpu-remote/device-accounting server))))

      ;; Releasing the resident buffer (without an explicit request word) advances past the
      ;; preserved watermark and frees the slot for a new resource.
      (let [gen (get-in (wgpu-remote/device-handles server) [:resources :buf/resident :dao.nao.wgpu/generation])
            rel (dissoc (buffer-release-cmd 1 4 :buf/resident gen 1) :dao.nao.wgpu/request)]
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client rel))))
        (wgpu-remote/pump! server client chan2)
        (is (= 0 (:resources (wgpu-remote/device-accounting server))))
        (is (empty? (:bound-resources @(:state client))))
        (is (= :dao.stream/ok
               (:dao.stream/outcome
                 (wgpu-remote/submit! client
                                      (dissoc (buffer-put-cmd 1 5 :buf/second 64)
                                              :dao.nao.wgpu/request)))))
        (wgpu-remote/pump! server client chan2)
        (is (= 1 (:resources (wgpu-remote/device-accounting server))))
        (is (= #{:buf/second} (:bound-resources @(:state client)))))

      ;; Advancing to a strictly newer epoch clears epoch-1 residency.
      (is (= 2 (wgpu-remote/reconnect! server)))
      (is (= 2 (:dao.nao.wgpu/epoch (wgpu-remote/negotiate! server client chan2 {}))))
      (is (empty? (:settled-resources @(:state client))))
      (is (empty? (:bound-resources @(:state client))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 2 1 :buf/e2 64)))))
      (wgpu-remote/pump! server client chan2)
      (is (= 1 (:resources (wgpu-remote/device-accounting server)))))
    (wgpu-remote/close-client! client)))


(deftest terminal-transport-loss-invalidates-pending-handshake
  (testing "Delayed negotiation reply cannot resurrect a session after facts reader closes"
    (let [{:keys [server client chan]} (setup-pair)
          step! (fn []
                  (swap! (:mirror-cursor chan)
                         #(wgpu-remote/serve-step! server
                                                   (:reader (:server-end chan))
                                                   %
                                                   (:writer (:server-end chan)))))]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client))))
      ;; Start a renegotiation and let the server mirror the reply onto control-replies,
      ;; without polling control-replies on the client yet.
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/request-negotiation! client {}))))
      (is (some? (:pending-handshake (wgpu-remote/client-state client))))
      (dotimes [_ 4] (step!))
      ;; Terminal transport loss on the facts reader invalidates the pending handshake.
      (stream/close! (:facts @(:state client)))
      (wgpu-remote/poll-facts! client)
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (nil? (:pending-handshake (wgpu-remote/client-state client))))
      ;; Polling the delayed negotiation reply drains/ignores it; session remains :lost.
      (dotimes [_ 4]
        (is (= :dao.stream/blocked (:dao.stream/outcome (wgpu-remote/poll-negotiation! client)))))
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (is (= :not-negotiated (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/dead 64)))))
      ;; Rebinding to a healthy channel and running a fresh negotiation restores the session.
      (let [chan2 (wgpu-remote/make-channel 256)]
        (wgpu-remote/rebind-channel! client (:channel chan2) (:client-end chan2))
        (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan2 {}))))
        (is (= :negotiated (:status (wgpu-remote/client-state client))))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client)))))
      (wgpu-remote/close-client! client)))

  (testing "Pending handshake on an unnegotiated session is also invalidated when facts reader closes"
    (let [{:keys [server client chan]} (setup-pair)
          step! (fn []
                  (swap! (:mirror-cursor chan)
                         #(wgpu-remote/serve-step! server
                                                   (:reader (:server-end chan))
                                                   %
                                                   (:writer (:server-end chan)))))]
      (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/request-negotiation! client {}))))
      (is (some? (:pending-handshake (wgpu-remote/client-state client))))
      (dotimes [_ 4] (step!))
      (stream/close! (:facts @(:state client)))
      (wgpu-remote/poll-facts! client)
      (is (nil? (:pending-handshake (wgpu-remote/client-state client))))
      (is (= :dao.stream/blocked (:dao.stream/outcome (wgpu-remote/poll-negotiation! client))))
      (is (= :unnegotiated (:status (wgpu-remote/client-state client))))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (wgpu-remote/close-client! client))))


(deftest fresh-handshake-cannot-reopen-terminally-disconnected-transport
  (testing "Closing the facts reader marks transport disconnected; request-negotiation! and negotiate! refuse until rebound"
    (let [{:keys [server client chan]} (setup-pair)]
      (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan {}))))
      (wgpu-remote/pump! server client chan)
      (stream/close! (:facts @(:state client)))
      (wgpu-remote/poll-facts! client)
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (true? (:transport-disconnected? (wgpu-remote/client-state client))))
      (let [req-res (wgpu-remote/request-negotiation! client {})
            neg-res (wgpu-remote/negotiate! server client chan {})]
        (is (= :dao.stream/refused (:dao.stream/outcome req-res)))
        (is (= :transport-disconnected (:dao.nao.wgpu/reason req-res)))
        (is (= :dao.stream/refused (:dao.stream/outcome neg-res)))
        (is (= :transport-disconnected (:dao.nao.wgpu/reason neg-res))))
      (is (nil? (:pending-handshake (wgpu-remote/client-state client))))
      (is (= :lost (:status (wgpu-remote/client-state client))))
      (is (= :not-negotiated (refusal (wgpu-remote/admit-compile! client))))
      (is (= :not-negotiated (refusal (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/dead 64)))))
      (let [chan2 (wgpu-remote/make-channel 256)]
        (wgpu-remote/rebind-channel! client (:channel chan2) (:client-end chan2))
        (is (false? (:transport-disconnected? (wgpu-remote/client-state client))))
        (is (= :negotiated (:dao.nao.wgpu.remote/status (wgpu-remote/negotiate! server client chan2 {}))))
        (is (= :negotiated (:status (wgpu-remote/client-state client))))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/admit-compile! client))))
        (is (= :dao.stream/ok (:dao.stream/outcome (wgpu-remote/submit! client (buffer-put-cmd 1 1 :buf/live 64)))))
        (wgpu-remote/pump! server client chan2)
        (is (= 1 (:resources (wgpu-remote/device-accounting server)))))
      (wgpu-remote/close-client! client))))
