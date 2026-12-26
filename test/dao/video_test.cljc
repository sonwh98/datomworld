(ns dao.video-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as host-bytes]
            [dao.stream :as stream]
            [dao.stream.memory-log :as log]
            [dao.video :as video]))


(defn- sample-desc
  ([] (sample-desc {}))
  ([overrides]
   (merge {:stream :stream/camera
           :generation 9
           :pts 180180
           :duration 3003
           :timescale 90000
           :clock :clock/media
           :mode :live
           :extent [1920 1080]
           :primaries :bt709
           :matrix :bt709
           :transfer :sdr
           :range :limited
           :chroma-siting :left
           :alpha :opaque
           :pixel-format :nv12}
          overrides)))


(defn- make-pool
  [overrides]
  (let [res (video/create-pool (merge {:max-decoders 2
                                       :max-queue 2
                                       :max-leases 2
                                       :max-bytes 4096
                                       :policy :drop-oldest}
                                      overrides))]
    (assert (= :ok (:status res)) (str "Expected valid pool, got: " res))
    (:pool res)))


(deftest descriptor-validation-and-keying
  (testing "pure semantic sample descriptors keyed by [stream generation pts]"
    (let [res (video/validate-descriptor (sample-desc))]
      (is (= :ok (:status res)))
      (is (= [:stream/camera 9 180180] (:key res)))
      (is (= :sdr (get-in res [:descriptor :hdr-tier]))))
    (let [hdr (video/validate-descriptor (sample-desc {:primaries :bt2020
                                                       :matrix :bt2020
                                                       :transfer :pq
                                                       :pixel-format :p010}))]
      (is (= :ok (:status hdr)))
      (is (= :tier-2 (get-in hdr [:descriptor :hdr-tier]))))
    (let [r8 (video/validate-descriptor (sample-desc {:pixel-format :r8-rg8
                                                      :range :full
                                                      :chroma-siting :center}))]
      (is (= :ok (:status r8)))
      (is (= :r8-rg8 (get-in r8 [:descriptor :pixel-format])))))
  (testing "invalid descriptors fail closed"
    (is (= :invalid-sample-key
           (:reason (video/validate-descriptor (dissoc (sample-desc) :pts)))))
    (is (= :invalid-sample-key
           (:reason (video/validate-descriptor (sample-desc {:generation -1})))))
    (is (= :invalid-descriptor
           (:reason (video/validate-descriptor (sample-desc {:extent [0 1080]})))))
    (is (= :invalid-color-facts
           (:reason (video/validate-descriptor (dissoc (sample-desc) :chroma-siting)))))
    (is (= :invalid-color-facts
           (:reason (video/validate-descriptor (sample-desc {:primaries :rec601})))))
    (is (= :invalid-color-facts
           (:reason (video/validate-descriptor (sample-desc {:pixel-format :yuv420p})))))))


(deftest local-only-byte-and-lease-isolation
  (testing "decoded bytes and lease tokens are strictly rejected from semantic descriptors and logs"
    (let [handle (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
          dirty-bytes (assoc (sample-desc) :bytes [1 2 3 4])
          dirty-planes (assoc (sample-desc) :planes {:luma "AAAA"})
          dirty-lease (assoc (sample-desc) :lease :lease/video-1 :token :token/local-1)]
      (is (= :local-data-in-semantic-descriptor
             (:reason (video/validate-descriptor dirty-bytes))))
      (is (= :local-data-in-semantic-log
             (:reason (video/publish-descriptor! handle dirty-bytes))))
      (is (= :local-data-in-semantic-log
             (:reason (video/publish-descriptor! handle dirty-planes))))
      (is (= :local-data-in-semantic-log
             (:reason (video/publish-descriptor! handle dirty-lease))))
      ;; Lease token or decoded payload embedded inside a retained field (e.g. :clock) must be rejected.
      (let [nested-dirty (sample-desc {:clock {:lease :lease/video-1
                                               :bytes (host-bytes/from-vector [1 2 3 4])}})
            token-clock (sample-desc {:clock :lease/video-1})
            map-clock (sample-desc {:clock {:name :clock/media}})
            unknown-key (assoc (sample-desc) :extra-local-field 42)]
        (is (= :local-data-in-semantic-descriptor
               (:reason (video/validate-descriptor nested-dirty))))
        (is (= :local-data-in-semantic-descriptor
               (:reason (video/semantic-descriptor nested-dirty))))
        (is (= :local-data-in-semantic-log
               (:reason (video/publish-descriptor! handle nested-dirty))))
        (is (= :local-data-in-semantic-log
               (:reason (video/publish-descriptor! handle token-clock))))
        (is (= :invalid-descriptor
               (:reason (video/publish-descriptor! handle map-clock))))
        (is (= :invalid-descriptor
               (:reason (video/publish-descriptor! handle unknown-key)))))
      ;; Nothing was appended to the semantic log on refusal.
      (let [cur (:dao.stream/cursor (stream/cursor handle :dao.stream/oldest))]
        (is (= :dao.stream/blocked (:dao.stream/outcome (stream/next handle cur)))))
      ;; Projecting through semantic-descriptor strips local-only fields cleanly.
      (let [pool (make-pool {})
            enq (video/enqueue-frame pool {:descriptor (sample-desc)
                                           :completed-steps #{}
                                           :local-bytes {:luma "RAW-Y" :chroma "RAW-UV"}
                                           :byte-size 1024
                                           :arrival-us 1000
                                           :start-us 1000
                                           :end-us 34000})
            acq (video/acquire-lease (:pool enq) [:stream/camera 9 180180]
                                     {:now-us 1000 :ttl-us 33000})
            lease (:lease acq)
            projected (video/semantic-descriptor (merge (sample-desc) lease {:local-bytes "RAW"}))
            pub (video/publish-descriptor! handle (:descriptor projected))
            cur (:dao.stream/cursor (stream/cursor handle :dao.stream/oldest))
            logged (:dao.stream/value (stream/next handle cur))]
        (is (= :ok (:status projected)))
        (is (= :ok (:status pub)))
        (is (= [:stream/camera 9 180180] (:sample-key logged)))
        (is (not (video/contains-local-only? logged)))
        (is (nil? (:lease logged)))
        (is (nil? (:token logged)))
        (is (nil? (:local-bytes logged)))
        ;; Local bytes remain accessible only through the local pool with active lease.
        (let [lb (video/local-bytes (:pool acq) (:lease lease) 2000)]
          (is (= :ok (:status lb)))
          (is (= {:luma "RAW-Y" :chroma "RAW-UV"} (:local-bytes lb))))))))


(deftest unbounded-allocation-refused
  (testing "pool creation rejects missing, zero, negative, or non-integer bounds"
    (doseq [bad [{:max-decoders nil :max-queue 2 :max-leases 2 :max-bytes 1024 :policy :drop-oldest}
                 {:max-decoders 0 :max-queue 2 :max-leases 2 :max-bytes 1024 :policy :drop-oldest}
                 {:max-decoders 2 :max-queue :unbounded :max-leases 2 :max-bytes 1024 :policy :drop-oldest}
                 {:max-decoders 2 :max-queue 2 :max-leases -1 :max-bytes 1024 :policy :drop-oldest}
                 {:max-decoders 2 :max-queue 2 :max-leases 2 :max-bytes 0 :policy :drop-oldest}]]
      (let [res (video/create-pool bad)]
        (is (= :refused (:status res)))
        (is (= :unbounded-allocation (:reason res)))))
    (is (= :invalid-policy
           (:reason (video/create-pool {:max-decoders 2 :max-queue 2 :max-leases 2
                                        :max-bytes 1024 :policy :block-forever}))))
    (is (= :invalid-wait-budget
           (:reason (video/create-pool {:max-decoders 2 :max-queue 2 :max-leases 2
                                        :max-bytes 1024 :policy :wait-bounded}))))))


(deftest lease-lifecycle-and-retirement
  (testing "acquire, expire, release, and drain reclaim slots and resident bytes cleanly"
    (let [pool (make-pool {:max-queue 2 :max-leases 1 :max-bytes 2048})
          f1 (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                        :completed-steps #{}
                                        :local-bytes "F1"
                                        :byte-size 1024
                                        :arrival-us 1000
                                        :start-us 1000
                                        :end-us 17000})
          f2 (video/enqueue-frame (:pool f1) {:descriptor (sample-desc {:pts 200})
                                              :completed-steps #{:chroma-upsample :matrix}
                                              :local-bytes "F2"
                                              :byte-size 1024
                                              :arrival-us 2000
                                              :start-us 17000
                                              :end-us 34000})
          acq1 (video/acquire-lease (:pool f2) [:stream/camera 9 100] {:now-us 1000 :ttl-us 5000})
          lease1 (:lease acq1)]
      (is (= :ok (:status acq1)))
      (is (= 2048 (:used-bytes (:pool acq1))))
      ;; Lease pool cap of 1 refuses second concurrent lease.
      (let [acq2 (video/acquire-lease (:pool acq1) [:stream/camera 9 200] {:now-us 2000 :ttl-us 5000})]
        (is (= :refused (:status acq2)))
        (is (= :lease-pool-exhausted (:reason acq2))))
      ;; Local bytes refused after expiry timestamp.
      (is (= :lease-expired (:reason (video/local-bytes (:pool acq1) (:lease lease1) 7000))))
      ;; Explicit retirement frees expired lease cleanly.
      (let [ret (video/retire-expired (:pool acq1) 7000)
            p-ret (:pool ret)]
        (is (= :ok (:status ret)))
        (is (= [(:lease lease1)] (:expired ret)))
        (is (empty? (:leases p-ret)))
        (is (contains? (:retired-leases p-ret) (:lease lease1)))
        ;; Now second lease succeeds.
        (let [acq2 (video/acquire-lease p-ret [:stream/camera 9 200] {:now-us 7000 :ttl-us 5000})
              rel2 (video/release-lease (:pool acq2) (get-in acq2 [:lease :lease]))
              drained (video/drain-pool (:pool rel2))]
          (is (= :ok (:status acq2)))
          (is (= :ok (:status rel2)))
          (is (zero? (:used-bytes (:pool drained))))
          (is (empty? (:queue (:pool drained))))
          (is (empty? (:frames (:pool drained))))
          (is (empty? (:leases (:pool drained))))
          (is (empty? (:retired-leases (:pool drained))))
          (is (empty? (:retired-lease-order (:pool drained))))))))

  (testing "leased samples are immutable until lease is released or retired"
    (let [pool (make-pool {:max-queue 2 :max-leases 2 :max-bytes 4096})
          f1 (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                        :completed-steps #{}
                                        :local-bytes "ORIGINAL-BYTES"
                                        :byte-size 1024})
          acq (video/acquire-lease (:pool f1) [:stream/camera 9 100] {:now-us 0 :ttl-us 10000})
          lease-id (get-in acq [:lease :lease])
          ;; Replacing a leased sample must be refused without altering bytes visible to the lease.
          rep (video/enqueue-frame (:pool acq) {:descriptor (sample-desc {:pts 100})
                                                :completed-steps #{}
                                                :local-bytes "MUTATED-BYTES"
                                                :byte-size 1024})]
      (is (= :refused (:status rep)))
      (is (= :sample-leased (:reason rep)))
      (is (= "ORIGINAL-BYTES"
             (:local-bytes (video/local-bytes (:pool rep) lease-id 1000))))
      ;; Once the lease is released, replacement succeeds cleanly.
      (let [rel (video/release-lease (:pool rep) lease-id)
            rep2 (video/enqueue-frame (:pool rel) {:descriptor (sample-desc {:pts 100})
                                                   :completed-steps #{}
                                                   :local-bytes "UPDATED-BYTES"
                                                   :byte-size 1024})
            acq2 (video/acquire-lease (:pool rep2) [:stream/camera 9 100] {:now-us 2000 :ttl-us 10000})]
        (is (= :ok (:status rep2)))
        (is (= "UPDATED-BYTES"
               (:local-bytes (video/local-bytes (:pool acq2) (get-in acq2 [:lease :lease]) 2000)))))))

  (testing "reserved decoder slot is rejected upfront or retired on :sample-leased refusal"
    ;; 1-decoder pool: upfront begin-decode on a leased sample is refused without consuming a slot.
    (let [pool (make-pool {:max-decoders 1 :max-queue 2 :max-leases 2 :max-bytes 4096})
          k [:stream/camera 9 100]
          f1 (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                        :completed-steps #{}
                                        :local-bytes "ORIGINAL"
                                        :byte-size 1024})
          acq (video/acquire-lease (:pool f1) k {:now-us 0 :ttl-us 10000})
          bd-leased (video/begin-decode (:pool acq) {:sample-key k :now-us 100 :deadline-us 5000})]
      (is (= :refused (:status bd-leased)))
      (is (= :sample-leased (:reason bd-leased)))
      (is (= 0 (:active-decoders (:pool bd-leased))))
      (is (empty? (:in-flight (:pool bd-leased)))))
    ;; 1-decoder pool: if begin-decode reserved a slot BEFORE lease acquisition,
    ;; terminal :sample-leased refusal in enqueue-frame retires the slot cleanly.
    (let [pool (make-pool {:max-decoders 1 :max-queue 2 :max-leases 2 :max-bytes 4096})
          k [:stream/camera 9 100]
          k2 [:stream/camera 9 200]
          f1 (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                        :completed-steps #{}
                                        :local-bytes "ORIGINAL"
                                        :byte-size 1024})
          bd1 (video/begin-decode (:pool f1) {:sample-key k :now-us 0 :deadline-us 5000})
          acq (video/acquire-lease (:pool bd1) k {:now-us 100 :ttl-us 10000})
          rep (video/enqueue-frame (:pool acq) {:descriptor (sample-desc {:pts 100})
                                                :reservation-id (:reservation-id bd1)
                                                :completed-steps #{}
                                                :local-bytes "MUTATED"
                                                :byte-size 1024})
          bd2 (video/begin-decode (:pool rep) {:sample-key k2 :now-us 200 :deadline-us 5000})]
      (is (= :ok (:status bd1)))
      (is (= 1 (:active-decoders (:pool bd1))))
      (is (= :refused (:status rep)))
      (is (= :sample-leased (:reason rep)))
      (is (= 0 (:active-decoders (:pool rep))))
      (is (empty? (:in-flight (:pool rep))))
      (is (= :ok (:status bd2)))
      (is (= 1 (:active-decoders (:pool bd2))))))

  (testing "reserved decoder slot is retired on early Tier 3 and invalid-descriptor refusals"
    ;; 1-decoder pool with :drop-newest: early :tier3-hdr-blocked refusal must retire the reserved slot
    ;; so the next valid decode is admitted rather than dropped.
    (let [pool (make-pool {:max-decoders 1 :max-queue 2 :max-leases 2
                           :max-bytes 4096 :policy :drop-newest})
          k1 [:stream/camera 9 100]
          k2 [:stream/camera 9 200]
          bd1 (video/begin-decode pool {:sample-key k1 :now-us 0 :deadline-us 5000})
          t3 (video/enqueue-frame (:pool bd1) {:descriptor (sample-desc {:pts 100
                                                                         :primaries :bt2020
                                                                         :matrix :bt2020
                                                                         :transfer :pq
                                                                         :pixel-format :p010})
                                               :reservation-id (:reservation-id bd1)
                                               :tone-map :reinhard
                                               :completed-steps #{}
                                               :local-bytes "HDR"
                                               :byte-size 1024})
          bd2 (video/begin-decode (:pool t3) {:sample-key k2 :now-us 100 :deadline-us 5000})]
      (is (= :ok (:status bd1)))
      (is (= 1 (:active-decoders (:pool bd1))))
      (is (= :refused (:status t3)))
      (is (= :tier3-hdr-blocked (:reason t3)))
      (is (= 0 (:active-decoders (:pool t3))))
      (is (empty? (:in-flight (:pool t3))))
      (is (= :ok (:status bd2)))
      (is (= 1 (:active-decoders (:pool bd2)))))
    ;; 1-decoder pool with :drop-newest: early :invalid-descriptor refusal must retire the reserved slot.
    (let [pool (make-pool {:max-decoders 1 :max-queue 2 :max-leases 2
                           :max-bytes 4096 :policy :drop-newest})
          k1 [:stream/camera 9 100]
          k2 [:stream/camera 9 200]
          bd1 (video/begin-decode pool {:sample-key k1 :now-us 0 :deadline-us 5000})
          bad-desc (video/enqueue-frame (:pool bd1) {:descriptor (sample-desc {:pts 100 :extent [0 1080]})
                                                     :reservation-id (:reservation-id bd1)
                                                     :completed-steps #{}
                                                     :local-bytes "BAD"
                                                     :byte-size 1024})
          bd2 (video/begin-decode (:pool bad-desc) {:sample-key k2 :now-us 100 :deadline-us 5000})]
      (is (= :ok (:status bd1)))
      (is (= :refused (:status bad-desc)))
      (is (= :invalid-descriptor (:reason bad-desc)))
      (is (= 0 (:active-decoders (:pool bad-desc))))
      (is (empty? (:in-flight (:pool bad-desc))))
      (is (= :ok (:status bd2)))
      (is (= 1 (:active-decoders (:pool bd2)))))
    ;; 1-decoder pool: request-level :sample-key also retires slot when descriptor lacks a valid key.
    (let [pool (make-pool {:max-decoders 1 :max-queue 2 :max-leases 2
                           :max-bytes 4096 :policy :drop-newest})
          k1 [:stream/camera 9 100]
          k2 [:stream/camera 9 200]
          bd1 (video/begin-decode pool {:sample-key k1 :now-us 0 :deadline-us 5000})
          bad-desc (video/enqueue-frame (:pool bd1) {:sample-key k1
                                                     :reservation-id (:reservation-id bd1)
                                                     :descriptor (dissoc (sample-desc {:pts 100}) :pts)
                                                     :completed-steps #{}
                                                     :local-bytes "BAD"
                                                     :byte-size 1024})
          bd2 (video/begin-decode (:pool bad-desc) {:sample-key k2 :now-us 100 :deadline-us 5000})]
      (is (= :refused (:status bad-desc)))
      (is (= :invalid-sample-key (:reason bad-desc)))
      (is (= 0 (:active-decoders (:pool bad-desc))))
      (is (empty? (:in-flight (:pool bad-desc))))
      (is (= :ok (:status bd2)))))

  (testing "duplicate in-flight reservations are rejected upfront and never leak decoder capacity"
    ;; 2-decoder pool with :drop-newest: duplicate begin-decode for the same sample-key
    ;; must be refused without consuming a second slot, and :active-decoders must always
    ;; strictly equal (count (:in-flight pool)) before and after refusals/completions.
    (let [pool (make-pool {:max-decoders 2 :max-queue 2 :max-leases 2
                           :max-bytes 4096 :policy :drop-newest})
          k1 [:stream/camera 9 100]
          k2 [:stream/camera 9 200]
          k3 [:stream/camera 9 300]
          bd1 (video/begin-decode pool {:sample-key k1 :now-us 0 :deadline-us 5000})
          p1 (:pool bd1)
          bd-dup (video/begin-decode p1 {:sample-key k1 :now-us 10 :deadline-us 5000})
          p-dup (:pool bd-dup)
          bad-req {:descriptor (sample-desc {:pts 100 :extent [0 1080]})
                   :completed-steps #{}
                   :local-bytes "BAD"
                   :byte-size 1024}
          ref1 (video/enqueue-frame p-dup (assoc bad-req :reservation-id (:reservation-id bd1)))
          p-ref1 (:pool ref1)
          ref2 (video/enqueue-frame p-ref1 bad-req)
          p-ref2 (:pool ref2)
          bd2 (video/begin-decode p-ref2 {:sample-key k2 :now-us 100 :deadline-us 5000})
          p-bd2 (:pool bd2)
          bd3 (video/begin-decode p-bd2 {:sample-key k3 :now-us 110 :deadline-us 5000})
          p-bd3 (:pool bd3)
          enq2 (video/enqueue-frame p-bd3 {:descriptor (sample-desc {:pts 200})
                                           :reservation-id (:reservation-id bd2)
                                           :completed-steps #{}
                                           :local-bytes "F2"
                                           :byte-size 1024})
          p-enq2 (:pool enq2)
          enq3 (video/enqueue-frame p-enq2 {:descriptor (sample-desc {:pts 300})
                                            :reservation-id (:reservation-id bd3)
                                            :completed-steps #{}
                                            :local-bytes "F3"
                                            :byte-size 1024})
          p-enq3 (:pool enq3)]
      (is (= 0 (:active-decoders pool) (count (:in-flight pool))))
      (is (= :ok (:status bd1)))
      (is (= 1 (:active-decoders p1) (count (:in-flight p1))))
      (is (= :refused (:status bd-dup)))
      (is (= :duplicate-in-flight (:reason bd-dup)))
      (is (= 1 (:active-decoders p-dup) (count (:in-flight p-dup))))
      (is (= :refused (:status ref1)))
      (is (= 0 (:active-decoders p-ref1) (count (:in-flight p-ref1))))
      (is (= :refused (:status ref2)))
      (is (= 0 (:active-decoders p-ref2) (count (:in-flight p-ref2))))
      ;; Both subsequent distinct decode requests are admitted (full 2-decoder capacity intact).
      (is (= :ok (:status bd2)))
      (is (= 1 (:active-decoders p-bd2) (count (:in-flight p-bd2))))
      (is (= :ok (:status bd3)))
      (is (= 2 (:active-decoders p-bd3) (count (:in-flight p-bd3))))
      ;; Completions retire slots cleanly while preserving active-decoders == count(in-flight).
      (is (= :ok (:status enq2)))
      (is (= 1 (:active-decoders p-enq2) (count (:in-flight p-enq2))))
      (is (= :ok (:status enq3)))
      (is (= 0 (:active-decoders p-enq3) (count (:in-flight p-enq3))))))

  (testing ":retired-leases history is strictly bounded and cleared on drain"
    (let [pool (make-pool {:max-queue 2 :max-leases 2 :max-bytes 4096 :max-retired-leases 2})
          p0 (:pool (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                               :completed-steps #{}
                                               :local-bytes "F"
                                               :byte-size 1024}))
          p-after (reduce (fn [p i]
                            (let [acq (video/acquire-lease p [:stream/camera 9 100]
                                                           {:now-us (* i 1000) :ttl-us 500})
                                  rel (video/release-lease (:pool acq) (get-in acq [:lease :lease]))]
                              (:pool rel)))
                          p0
                          (range 5))]
      (is (<= (count (:retired-leases p-after)) 2))
      (is (<= (count (:retired-lease-order p-after)) 2))
      (let [drained (:pool (video/drain-pool p-after))]
        (is (empty? (:retired-leases drained)))
        (is (empty? (:retired-lease-order drained)))))))


(deftest bounded-pool-pressure-drop-vs-wait-policies
  (testing ":drop-oldest evicts oldest queued frame while preserving active-lease residency"
    (let [pool (make-pool {:max-queue 2 :max-leases 2 :max-bytes 2048 :policy :drop-oldest})
          r1 (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                        :completed-steps #{} :local-bytes "1" :byte-size 1024})
          r2 (video/enqueue-frame (:pool r1) {:descriptor (sample-desc {:pts 200})
                                              :completed-steps #{} :local-bytes "2" :byte-size 1024})
          r3 (video/enqueue-frame (:pool r2) {:descriptor (sample-desc {:pts 300})
                                              :completed-steps #{} :local-bytes "3" :byte-size 1024})
          p3 (:pool r3)]
      (is (= :ok (:status r3)))
      (is (= [[:stream/camera 9 100]] (:dropped r3)))
      (is (= [[:stream/camera 9 200] [:stream/camera 9 300]] (:queue p3)))
      (is (= 2048 (:used-bytes p3)))
      ;; If both resident frames are actively leased, byte budget cannot be exceeded.
      (let [l2 (video/acquire-lease p3 [:stream/camera 9 200] {:now-us 0 :ttl-us 10000})
            l3 (video/acquire-lease (:pool l2) [:stream/camera 9 300] {:now-us 0 :ttl-us 10000})
            r4 (video/enqueue-frame (:pool l3) {:descriptor (sample-desc {:pts 400})
                                                :completed-steps #{} :local-bytes "4" :byte-size 1024})]
        (is (= :refused (:status r4)))
        (is (= :byte-budget-exhausted (:reason r4)))
        (is (<= (:used-bytes (:pool r4)) 2048)))))

  (testing "eviction recomputes residency and queue membership so resident bytes never exceed max-bytes"
    (let [pool (make-pool {:max-queue 2 :max-leases 2 :max-bytes 8 :policy :drop-oldest})
          r1 (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                        :completed-steps #{} :local-bytes "1" :byte-size 4})
          r2 (video/enqueue-frame (:pool r1) {:descriptor (sample-desc {:pts 200})
                                              :completed-steps #{} :local-bytes "2" :byte-size 4})
          ;; Pin k2 with an active lease (4 bytes resident), then try replacing k1 with an 8-byte frame.
          l2 (video/acquire-lease (:pool r2) [:stream/camera 9 200] {:now-us 0 :ttl-us 10000})
          r3 (video/enqueue-frame (:pool l2) {:descriptor (sample-desc {:pts 100})
                                              :completed-steps #{} :local-bytes "1-big" :byte-size 8})
          p3 (:pool r3)
          actual-bytes (reduce + 0 (map :byte-size (vals (:frames p3))))]
      (is (= :refused (:status r3)))
      (is (= :byte-budget-exhausted (:reason r3)))
      (is (= 4 actual-bytes))
      (is (= actual-bytes (:used-bytes p3)))
      (is (<= actual-bytes 8))
      ;; When neither frame is leased, replacing k1 with 8 bytes evicts both and admits k1 cleanly.
      (let [r4 (video/enqueue-frame (:pool r2) {:descriptor (sample-desc {:pts 100})
                                                :completed-steps #{} :local-bytes "1-big" :byte-size 8})
            p4 (:pool r4)
            actual4 (reduce + 0 (map :byte-size (vals (:frames p4))))]
        (is (= :ok (:status r4)))
        (is (= [[:stream/camera 9 100]] (:queue p4)))
        (is (= 8 actual4))
        (is (= 8 (:used-bytes p4))))))

  (testing ":drop-newest drops incoming frame without disturbing existing queue"
    (let [pool (make-pool {:max-queue 1 :max-leases 1 :max-bytes 2048 :policy :drop-newest})
          r1 (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                        :completed-steps #{} :local-bytes "1" :byte-size 1024})
          r2 (video/enqueue-frame (:pool r1) {:descriptor (sample-desc {:pts 200})
                                              :completed-steps #{} :local-bytes "2" :byte-size 1024})]
      (is (= :dropped (:status r2)))
      (is (= :drop-newest (:reason r2)))
      (is (= [[:stream/camera 9 100]] (:queue (:pool r2))))))

  (testing ":wait-bounded waits only within display deadline, refuses past deadline"
    (let [pool (make-pool {:max-decoders 1 :max-queue 1 :max-leases 1
                           :max-bytes 2048 :policy :wait-bounded :wait-budget-us 4000})
          d1 (video/begin-decode pool {:sample-key [:stream/camera 9 100] :now-us 1000 :deadline-us 16000})
          ;; Second decoder request fits within display deadline (1000 + 4000 <= 16000).
          d2-wait (video/begin-decode (:pool d1) {:sample-key [:stream/camera 9 200]
                                                  :now-us 1000 :deadline-us 16000})
          ;; Past deadline (14000 + 4000 > 16000) -> refused, never waits unboundedly.
          d2-late (video/begin-decode (:pool d1) {:sample-key [:stream/camera 9 200]
                                                  :now-us 14000 :deadline-us 16000})]
      (is (= :ok (:status d1)))
      (is (= :wait (:status d2-wait)))
      (is (= 5000 (:wait-until-us d2-wait)))
      (is (= :refused (:status d2-late)))
      (is (= :deadline-exceeded (:reason d2-late)))
      ;; Queue saturation under :wait-bounded also enforces display deadline.
      (let [f1 (video/enqueue-frame (:pool d1) {:descriptor (sample-desc {:pts 100})
                                                :reservation-id (:reservation-id d1)
                                                :completed-steps #{} :local-bytes "1" :byte-size 1024})
            f2-wait (video/enqueue-frame (:pool f1) {:descriptor (sample-desc {:pts 200})
                                                     :completed-steps #{} :local-bytes "2" :byte-size 1024
                                                     :now-us 10000 :deadline-us 16000})
            f2-late (video/enqueue-frame (:pool f1) {:descriptor (sample-desc {:pts 200})
                                                     :completed-steps #{} :local-bytes "2" :byte-size 1024
                                                     :now-us 13000 :deadline-us 16000})]
        (is (= :wait (:status f2-wait)))
        (is (= :refused (:status f2-late)))
        (is (= :deadline-exceeded (:reason f2-late)))))))


(deftest delayed-video-cadence-and-generation-selection
  (testing "selects by PTS (never arrival order), refuses delayed samples and stale generations"
    (let [pool (make-pool {:max-queue 4 :max-bytes 8192})
          ;; Enqueue PTS 300 before PTS 100 (out-of-order decode arrival).
          p1 (:pool (video/enqueue-frame pool {:descriptor (sample-desc {:pts 300})
                                               :completed-steps #{} :local-bytes "300" :byte-size 1024}))
          p2 (:pool (video/enqueue-frame p1 {:descriptor (sample-desc {:pts 100})
                                             :completed-steps #{} :local-bytes "100" :byte-size 1024}))]
      ;; Delayed video: no sample <= PTS 50 has arrived yet.
      (is (= :delayed-sample
             (:reason (video/select-sample p2 {:stream :stream/camera :generation 9 :target-pts 50}))))
      ;; At target-pts 250, selects PTS 100 (not PTS 300 even though 300 arrived first).
      (is (= [:stream/camera 9 100]
             (:sample-key (video/select-sample p2 {:stream :stream/camera :generation 9 :target-pts 250}))))
      ;; Live max-age check converts PTS ticks via declared timescale (90 kHz: 150 ticks = 1666 us).
      (let [stale (video/select-sample p2 {:stream :stream/camera :generation 9
                                           :target-pts 250 :mode :live :max-age-us 1000})
            fresh (video/select-sample p2 {:stream :stream/camera :generation 9
                                           :target-pts 250 :mode :live :max-age-us 2000})]
        (is (= :stale-sample (:reason stale)))
        (is (= 1666 (:age-us stale)))
        (is (= 90000 (:timescale stale)))
        (is (= :ok (:status fresh)))
        (is (= [:stream/camera 9 100] (:sample-key fresh))))
      ;; VOD seek increments generation -> old generation 9 samples are not returned for gen 10.
      (is (= :delayed-sample
             (:reason (video/select-sample p2 {:stream :stream/camera :generation 10
                                               :target-pts 300 :mode :vod})))))))


(deftest unknown-ownership-and-d5-tier3-hdr-refusal
  (testing "unknown conversion ownership fails closed"
    (let [pool (make-pool {})]
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc)
                                                 :completed-steps nil
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc)
                                                 :completed-steps #{:chroma-upsample}
                                                 :ownership :unknown
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc)
                                                 :completed-steps #{:chroma-upsample :matrix}
                                                 :ownership :bogus
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc)
                                                 :completed-steps #{:chroma-upsample :matrix}
                                                 :ownership nil
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      ;; Claiming [:matrix] without :chroma-upsample on subsampled YUV must fail closed.
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc)
                                                 :completed-steps [:matrix]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc)
                                                 :completed-steps #{:mystery-step}
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      ;; Out-of-order or duplicate sequential :completed-steps must be rejected before set conversion.
      (is (= :unknown-conversion-ownership
             (:reason (video/normalize-completed-steps [:transfer :matrix :chroma-upsample]))))
      (is (= :unknown-conversion-ownership
             (:reason (video/normalize-completed-steps [:matrix :chroma-upsample]))))
      (is (= :unknown-conversion-ownership
             (:reason (video/normalize-completed-steps [:chroma-upsample :chroma-reconstruct]))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc)
                                                 :completed-steps [:transfer :matrix :chroma-upsample]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :ok
             (:status (video/normalize-completed-steps [:chroma-upsample :matrix :transfer]))))
      (let [pre-enc (video/normalize-completed-steps
                      [:range-expand :chroma-reconstruct :matrix-convert :unpremultiply :transfer-decode])]
        (is (= :ok (:status pre-enc)))
        (is (= [:range-expand :chroma-reconstruct :matrix-convert :unpremultiply :transfer-decode]
               (:steps pre-enc))))
      (is (= :unknown-conversion-ownership
             (:reason (video/normalize-completed-steps
                        [:range-expand :chroma-reconstruct :matrix-convert :transfer-decode :unpremultiply]))))
      ;; Unordered sets containing both :encode-srgb and :unpremultiply are ambiguous and must fail closed.
      (is (= :unknown-conversion-ownership
             (:reason (video/normalize-completed-steps
                        #{:range-expand :chroma-reconstruct :matrix-convert
                          :encode-srgb :premultiply :unpremultiply}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc {:pixel-format :rgba8unorm
                                                                           :range :full
                                                                           :transfer :srgb
                                                                           :alpha :premultiplied
                                                                           :premultiplied-in :encoded-domain})
                                                 :completed-steps #{:range-expand :chroma-reconstruct
                                                                    :matrix-convert :encode-srgb
                                                                    :premultiply :unpremultiply}
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      ;; Contradictory :delivered-transfer vs :completed-steps / source :transfer must fail closed.
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc {:delivered-transfer :linear})
                                                 :completed-steps [:chroma-upsample :matrix]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc {:transfer :pq
                                                                           :pixel-format :p010
                                                                           :delivered-transfer :linear})
                                                 :completed-steps [:chroma-upsample :matrix]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc {:delivered-transfer :srgb})
                                                 :completed-steps [:chroma-upsample :matrix :transfer]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc {:delivered-transfer :pq})
                                                 :completed-steps [:chroma-upsample :matrix]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :ok
             (:status (video/enqueue-frame pool {:descriptor (sample-desc {:delivered-transfer :linear})
                                                 :completed-steps [:chroma-upsample :matrix :transfer]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      ;; Contradictory :delivered-space vs :delivered-transfer / source :transfer must fail closed.
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc {:primaries :bt2020
                                                                           :matrix :bt2020
                                                                           :transfer :pq
                                                                           :pixel-format :p010
                                                                           :delivered-space :srgb
                                                                           :delivered-transfer :pq})
                                                 :completed-steps [:chroma-upsample :matrix]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc {:primaries :bt2020
                                                                           :matrix :bt2020
                                                                           :transfer :hlg
                                                                           :pixel-format :p010
                                                                           :delivered-space :srgb
                                                                           :delivered-transfer :hlg})
                                                 :completed-steps [:chroma-upsample :matrix]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc {:primaries :bt2020
                                                                           :matrix :bt2020
                                                                           :transfer :pq
                                                                           :pixel-format :p010
                                                                           :delivered-space :srgb})
                                                 :completed-steps [:chroma-upsample :matrix]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/validate-conversion-prerequisites
                        {:pixel-format :rgba16float
                         :transfer :pq
                         :delivered-space :linear-srgb
                         :delivered-transfer :pq}
                        #{:range-expand :chroma-reconstruct :matrix-convert :transfer-decode}))))
      (is (= :unknown-conversion-ownership
             (:reason (video/enqueue-frame pool {:descriptor (sample-desc {:delivered-space :linear-bt709
                                                                           :delivered-transfer :srgb})
                                                 :completed-steps [:chroma-upsample :matrix :transfer]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))
      (is (= :ok
             (:status (video/enqueue-frame pool {:descriptor (sample-desc {:primaries :bt2020
                                                                           :matrix :bt2020
                                                                           :transfer :pq
                                                                           :pixel-format :rgba8unorm
                                                                           :range :full
                                                                           :delivered-space :srgb
                                                                           :delivered-transfer :srgb})
                                                 :completed-steps [:range-expand :chroma-reconstruct
                                                                   :matrix-convert :transfer-decode
                                                                   :luminance-normalize :primary-convert
                                                                   :encode-srgb]
                                                 :local-bytes "X"
                                                 :byte-size 1024}))))))

  (testing "D5: Tier 1/2 pre-tone-map HDR admitted; Tier 3 tone-map/bloom/iterative HDR refused"
    (let [pool (make-pool {})
          t1 (video/validate-descriptor (sample-desc {:primaries :bt2020 :matrix :bt2020
                                                      :transfer :pq :pixel-format :p010
                                                      :hdr-tier :tier-1}))
          t2 (video/validate-descriptor (sample-desc {:primaries :bt2020 :matrix :bt2020
                                                      :transfer :hlg :pixel-format :p010
                                                      :hdr-tier :tier-2}))]
      (is (= :ok (:status t1)))
      (is (= :ok (:status t2)))
      (doseq [bad [(sample-desc {:primaries :bt2020 :transfer :pq :pixel-format :p010 :hdr-tier :tier-3})
                   (sample-desc {:primaries :bt2020 :transfer :pq :pixel-format :p010 :hdr-tier :tier-2 :tier 3})
                   (sample-desc {:primaries :bt2020 :transfer :pq :pixel-format :p010 :tone-map :reinhard})
                   (sample-desc {:primaries :bt2020 :transfer :pq :pixel-format :p010 :bloom 0.15})
                   (sample-desc {:primaries :bt2020 :transfer :pq :pixel-format :p010 :iterative-hdr true})
                   (sample-desc {:primaries :bt2020 :transfer :pq :pixel-format :p010 :iterative-hdr :multi-pass})]]
        (let [res (video/validate-descriptor bad)
              proj (video/semantic-descriptor bad)]
          (is (= :refused (:status res)))
          (is (= :tier3-hdr-blocked (:reason res)))
          (is (= :refused (:status proj)))
          (is (= :tier3-hdr-blocked (:reason proj)))))
      (doseq [bad-req [{:descriptor (sample-desc {:primaries :bt2020 :matrix :bt2020
                                                  :transfer :pq :pixel-format :p010})
                        :completed-steps #{:tone-map}
                        :local-bytes "HDR"
                        :byte-size 1024}
                       ;; Top-level :hdr-tier :tier-3 on enqueue request must not be bypassed.
                       {:descriptor (sample-desc {:primaries :bt2020 :matrix :bt2020
                                                  :transfer :pq :pixel-format :p010})
                        :hdr-tier :tier-3
                        :completed-steps #{}
                        :local-bytes "HDR"
                        :byte-size 1024}
                       ;; Conflicting :hdr-tier :tier-2 cannot mask :tier 3.
                       {:descriptor (sample-desc {:primaries :bt2020 :matrix :bt2020
                                                  :transfer :pq :pixel-format :p010
                                                  :hdr-tier :tier-2})
                        :tier 3
                        :completed-steps #{}
                        :local-bytes "HDR"
                        :byte-size 1024}]]
        (let [enq-t3 (video/enqueue-frame pool bad-req)]
          (is (= :refused (:status enq-t3)))
          (is (= :tier3-hdr-blocked (:reason enq-t3))))))))


(deftest publish-descriptor-maps-stream-append-outcomes
  (testing "publish-descriptor! returns :refused when stream/append! returns a non-ok outcome"
    (let [handle (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))]
      (stream/close! handle)
      (let [res (video/publish-descriptor! handle (sample-desc))]
        (is (= :refused (:status res)))
        (is (= :stream-closed (:reason res)))
        (is (= :dao.stream/closed (:outcome res)))
        (is (= :dao.stream/closed (get-in res [:append-result :dao.stream/outcome])))))
    #?(:cljd
       (is true
           "outcome-mapping spy needs with-redefs, unavailable on ClojureDart; the closed-handle refusal above runs on every host")
       :default
       (doseq [[outcome expected-reason]
               [[:dao.stream/full :stream-full]
                [:dao.stream/closed :stream-closed]
                [:dao.stream/invalid-value :stream-invalid-value]
                [:dao.stream/refused :stream-refused]
                [:dao.stream/transport-error :stream-transport-error]
                [:dao.stream/unexpected :stream-append-failed]]]
         (with-redefs [stream/append! (fn [_ _] {:dao.stream/outcome outcome})]
           (let [res (video/publish-descriptor! :mock-handle (sample-desc))]
             (is (= :refused (:status res)))
             (is (= expected-reason (:reason res)))
             (is (= outcome (:outcome res)))
             (is (= {:dao.stream/outcome outcome} (:append-result res)))))))))


(deftest queue-and-reservation-liveness-under-drop-newest-and-wait-bounded
  (testing "retire-expired frees expired leased frames so :drop-newest and :wait-bounded make progress"
    (doseq [policy-opts [{:policy :drop-newest}
                         {:policy :wait-bounded :wait-budget-us 4000}]]
      (let [pool (make-pool (merge {:max-decoders 2 :max-queue 1 :max-leases 1 :max-bytes 2048}
                                   policy-opts))
            f1 (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                          :completed-steps #{}
                                          :local-bytes "F1"
                                          :byte-size 1024})
            acq (video/acquire-lease (:pool f1) [:stream/camera 9 100] {:now-us 1000 :ttl-us 5000})
            ret (video/retire-expired (:pool acq) 7000)
            f2 (video/enqueue-frame (:pool ret) {:descriptor (sample-desc {:pts 200})
                                                 :completed-steps #{}
                                                 :local-bytes "F2"
                                                 :byte-size 1024
                                                 :now-us 7000
                                                 :deadline-us 16000})]
        (is (= :ok (:status f1)))
        (is (= :ok (:status acq)))
        (is (= :ok (:status ret)))
        (is (= [(get-in acq [:lease :lease])] (:expired ret)))
        (is (= [[:stream/camera 9 100]] (:retired-frames ret)))
        (is (empty? (:queue (:pool ret))))
        (is (zero? (:used-bytes (:pool ret))))
        (is (= :ok (:status f2)))
        (is (= [[:stream/camera 9 200]] (:queue (:pool f2)))))))

  (testing "explicit retire-frame and release-lease {:retire-frame? true} reclaim queue slots"
    (let [pool (make-pool {:max-decoders 2 :max-queue 1 :max-leases 1
                           :max-bytes 2048 :policy :drop-newest})
          f1 (video/enqueue-frame pool {:descriptor (sample-desc {:pts 100})
                                        :completed-steps #{}
                                        :local-bytes "F1"
                                        :byte-size 1024})
          acq (video/acquire-lease (:pool f1) [:stream/camera 9 100] {:now-us 0 :ttl-us 5000})
          ret-while-leased (video/retire-frame (:pool acq) [:stream/camera 9 100])
          rel (video/release-lease (:pool acq) (get-in acq [:lease :lease]))
          ret-ok (video/retire-frame (:pool rel) [:stream/camera 9 100])
          f2 (video/enqueue-frame (:pool ret-ok) {:descriptor (sample-desc {:pts 200})
                                                  :completed-steps #{}
                                                  :local-bytes "F2"
                                                  :byte-size 1024})
          acq2 (video/acquire-lease (:pool f2) [:stream/camera 9 200] {:now-us 100 :ttl-us 5000})
          rel-retire (video/release-lease (:pool acq2) (get-in acq2 [:lease :lease])
                                          {:retire-frame? true})]
      (is (= :refused (:status ret-while-leased)))
      (is (= :sample-leased (:reason ret-while-leased)))
      (is (= :ok (:status ret-ok)))
      (is (= [:stream/camera 9 100] (:retired ret-ok)))
      (is (empty? (:queue (:pool ret-ok))))
      (is (zero? (:used-bytes (:pool ret-ok))))
      (is (= :ok (:status f2)))
      (is (= :ok (:status rel-retire)))
      (is (= [:stream/camera 9 200] (:retired-frame rel-retire)))
      (is (empty? (:queue (:pool rel-retire))))
      (is (zero? (:used-bytes (:pool rel-retire))))))

  (testing "cancel-decode aborts an in-flight reservation so decoder capacity never stalls"
    (doseq [policy-opts [{:policy :drop-newest}
                         {:policy :wait-bounded :wait-budget-us 4000}]]
      (let [pool (make-pool (merge {:max-decoders 1 :max-queue 2 :max-leases 1 :max-bytes 2048}
                                   policy-opts))
            k1 [:stream/camera 9 100]
            k2 [:stream/camera 9 200]
            bd1 (video/begin-decode pool {:sample-key k1 :now-us 0 :deadline-us 16000})
            bd2-blocked (video/begin-decode (:pool bd1) {:sample-key k2 :now-us 100 :deadline-us 16000})
            cancelled (video/cancel-decode (:pool bd1) k1)
            cancel-missing (video/cancel-decode (:pool cancelled) k1)
            bd2-ok (video/begin-decode (:pool cancelled) {:sample-key k2 :now-us 200 :deadline-us 16000})]
        (is (= :ok (:status bd1)))
        (is (contains? #{:dropped :wait} (:status bd2-blocked)))
        (is (= :ok (:status cancelled)))
        (is (= k1 (:cancelled cancelled)))
        (is (= 0 (:active-decoders (:pool cancelled))))
        (is (= :refused (:status cancel-missing)))
        (is (= :decode-not-found (:reason cancel-missing)))
        (is (= :ok (:status bd2-ok)))
        (is (= [k2] (:in-flight (:pool bd2-ok))))))))


(deftest decoder-bound-enforced-on-enqueue-completion
  (testing "evicted :drop-oldest decode cannot complete while replacement stays reserved"
    (let [pool (make-pool {:max-decoders 1 :max-queue 2 :max-leases 1
                           :max-bytes 4096 :policy :drop-oldest})
          k1 [:stream/camera 9 100]
          k2 [:stream/camera 9 200]
          bd1 (video/begin-decode pool {:sample-key k1 :now-us 0 :deadline-us 10000})
          bd2 (video/begin-decode (:pool bd1) {:sample-key k2 :now-us 100 :deadline-us 10000})
          late-k1 (video/enqueue-frame (:pool bd2) {:descriptor (sample-desc {:pts 100})
                                                    :completed-steps #{}
                                                    :local-bytes "LATE-K1"
                                                    :byte-size 1024})
          ok-k2 (video/enqueue-frame (:pool late-k1) {:descriptor (sample-desc {:pts 200})
                                                      :reservation-id (:reservation-id bd2)
                                                      :completed-steps #{}
                                                      :local-bytes "OK-K2"
                                                      :byte-size 1024})
          still-late-k1 (video/enqueue-frame (:pool ok-k2) {:descriptor (sample-desc {:pts 100})
                                                            :completed-steps #{}
                                                            :local-bytes "LATE-K1-AGAIN"
                                                            :byte-size 1024})]
      (is (= :ok (:status bd1)))
      (is (= :ok (:status bd2)))
      (is (= [k1] (:dropped bd2)))
      (is (= :refused (:status late-k1)))
      (is (= :decode-not-reserved (:reason late-k1)))
      (is (= [k2] (:in-flight (:pool late-k1))))
      (is (empty? (:queue (:pool late-k1))))
      (is (= :ok (:status ok-k2)))
      (is (= [k2] (:queue (:pool ok-k2))))
      (is (= :refused (:status still-late-k1)))
      (is (= :decode-not-reserved (:reason still-late-k1)))))

  (testing "late completion after drain-pool or cancel-decode is refused, and saturated pool refuses unreserved keys"
    (let [pool (make-pool {:max-decoders 1 :max-queue 2 :max-leases 1 :max-bytes 4096})
          k1 [:stream/camera 9 100]
          k2 [:stream/camera 9 200]
          bd1 (video/begin-decode pool {:sample-key k1 :now-us 0 :deadline-us 10000})
          unreserved-k2 (video/enqueue-frame (:pool bd1) {:descriptor (sample-desc {:pts 200})
                                                          :completed-steps #{}
                                                          :local-bytes "UNRESERVED"
                                                          :byte-size 1024})
          drained (video/drain-pool (:pool bd1))
          late-after-drain (video/enqueue-frame (:pool drained) {:descriptor (sample-desc {:pts 100})
                                                                 :completed-steps #{}
                                                                 :local-bytes "DRAINED"
                                                                 :byte-size 1024})
          bd2 (video/begin-decode (:pool drained) {:sample-key k2 :now-us 200 :deadline-us 10000})
          cancelled (video/cancel-decode (:pool bd2) k2)
          late-after-cancel (video/enqueue-frame (:pool cancelled) {:descriptor (sample-desc {:pts 200})
                                                                    :completed-steps #{}
                                                                    :local-bytes "CANCELLED"
                                                                    :byte-size 1024})
          strict-pool (make-pool {:max-decoders 2 :require-reservation? true})
          strict-unreserved (video/enqueue-frame strict-pool {:descriptor (sample-desc {:pts 300})
                                                              :completed-steps #{}
                                                              :local-bytes "STRICT"
                                                              :byte-size 1024})]
      (is (= :refused (:status unreserved-k2)))
      (is (= :decode-not-reserved (:reason unreserved-k2)))
      (is (= [k1] (:in-flight (:pool unreserved-k2))))
      (is (= :refused (:status late-after-drain)))
      (is (= :decode-not-reserved (:reason late-after-drain)))
      (is (= :refused (:status late-after-cancel)))
      (is (= :decode-not-reserved (:reason late-after-cancel)))
      (is (= :refused (:status strict-unreserved)))
      (is (= :decode-not-reserved (:reason strict-unreserved)))))

  (testing "canceled reservation-id cannot consume a subsequent reservation for the same sample key"
    (let [pool (make-pool {:max-decoders 2 :max-queue 2 :max-leases 2
                           :max-bytes 4096 :require-reservation? true})
          k [:stream/camera 9 100]
          desc (sample-desc {:pts 100})
          r1 (video/begin-decode pool {:sample-key k :now-us 0 :deadline-us 10000})
          cancelled (video/cancel-decode (:pool r1) k)
          r2 (video/begin-decode (:pool cancelled) {:sample-key k :now-us 100 :deadline-us 10000})
          ;; Stale completion carrying r1's reservation-id must be refused without consuming r2.
          stale-r1 (video/enqueue-frame (:pool r2) {:descriptor desc
                                                    :reservation-id (:reservation-id r1)
                                                    :completed-steps #{}
                                                    :local-bytes "STALE-OLD-BYTES"
                                                    :byte-size 1024})
          ;; Omitting :reservation-id under :require-reservation? true must also be refused.
          missing-id (video/enqueue-frame (:pool stale-r1) {:descriptor desc
                                                            :completed-steps #{}
                                                            :local-bytes "NO-RES-ID"
                                                            :byte-size 1024})
          ;; Legitimate completion with r2's reservation-id succeeds and stores the new bytes.
          ok-r2 (video/enqueue-frame (:pool missing-id) {:descriptor desc
                                                         :reservation-id (:reservation-id r2)
                                                         :completed-steps #{}
                                                         :local-bytes "FRESH-NEW-BYTES"
                                                         :byte-size 1024})
          acq (video/acquire-lease (:pool ok-r2) k {:now-us 200 :ttl-us 5000})
          lb (video/local-bytes (:pool acq) (get-in acq [:lease :lease]) 200)]
      (is (= :ok (:status r1)))
      (is (some? (:reservation-id r1)))
      (is (= :ok (:status cancelled)))
      (is (= :ok (:status r2)))
      (is (some? (:reservation-id r2)))
      (is (not= (:reservation-id r1) (:reservation-id r2)))
      (is (= :refused (:status stale-r1)))
      (is (= :decode-not-reserved (:reason stale-r1)))
      (is (= [k] (:in-flight (:pool stale-r1))))
      (is (empty? (:frames (:pool stale-r1))))
      (is (= :refused (:status missing-id)))
      (is (= :decode-not-reserved (:reason missing-id)))
      (is (= [k] (:in-flight (:pool missing-id))))
      (is (= :ok (:status ok-r2)))
      (is (empty? (:in-flight (:pool ok-r2))))
      (is (= :ok (:status lb)))
      (is (= "FRESH-NEW-BYTES" (:local-bytes lb)))))

  (testing "default pool (:require-reservation? false) requires matching :reservation-id when reserved, while admitting genuinely unreserved samples"
    (let [pool (make-pool {:max-decoders 2 :max-queue 2 :max-leases 2 :max-bytes 4096})
          k [:stream/camera 9 100]
          desc (sample-desc {:pts 100})
          r1 (video/begin-decode pool {:sample-key k :now-us 0 :deadline-us 10000})
          cancelled (video/cancel-decode (:pool r1) k)
          r2 (video/begin-decode (:pool cancelled) {:sample-key k :now-us 100 :deadline-us 10000})
          ;; Stale completion omitting :reservation-id must be refused without consuming r2.
          stale-no-id (video/enqueue-frame (:pool r2) {:descriptor desc
                                                       :completed-steps #{}
                                                       :local-bytes "STALE-OMITTED-ID"
                                                       :byte-size 1024})
          ;; Legitimate completion with r2's reservation-id succeeds.
          ok-r2 (video/enqueue-frame (:pool stale-no-id) {:descriptor desc
                                                          :reservation-id (:reservation-id r2)
                                                          :completed-steps #{}
                                                          :local-bytes "FRESH-R2-BYTES"
                                                          :byte-size 1024})
          ;; Genuinely unreserved sample (no active reservation, not aborted, below capacity) is admitted directly.
          direct (video/enqueue-frame (:pool ok-r2) {:descriptor (sample-desc {:pts 200})
                                                     :completed-steps #{}
                                                     :local-bytes "UNRESERVED-DIRECT"
                                                     :byte-size 1024})
          acq-r2 (video/acquire-lease (:pool direct) k {:now-us 200 :ttl-us 5000})
          lb-r2 (video/local-bytes (:pool acq-r2) (get-in acq-r2 [:lease :lease]) 200)]
      (is (= :refused (:status stale-no-id)))
      (is (= :decode-not-reserved (:reason stale-no-id)))
      (is (= [k] (:in-flight (:pool stale-no-id))))
      (is (= (:reservation-id r2) (get-in stale-no-id [:pool :reservations k])))
      (is (empty? (:frames (:pool stale-no-id))))
      (is (= :ok (:status ok-r2)))
      (is (empty? (:in-flight (:pool ok-r2))))
      (is (= :ok (:status direct)))
      (is (= [k [:stream/camera 9 200]] (:queue (:pool direct))))
      (is (= :ok (:status lb-r2)))
      (is (= "FRESH-R2-BYTES" (:local-bytes lb-r2)))))

  (testing ":wait-bounded preserves reservation across :wait so retry after retirement succeeds under :require-reservation? true"
    (let [pool (make-pool {:max-decoders 2 :max-queue 1 :max-leases 1 :max-bytes 2048
                           :policy :wait-bounded :wait-budget-us 4000 :require-reservation? true})
          k1 [:stream/camera 9 100]
          k2 [:stream/camera 9 200]
          bd1 (video/begin-decode pool {:sample-key k1 :now-us 0 :deadline-us 16000})
          enq1 (video/enqueue-frame (:pool bd1) {:descriptor (sample-desc {:pts 100})
                                                 :reservation-id (:reservation-id bd1)
                                                 :completed-steps #{}
                                                 :local-bytes "FRAME-1"
                                                 :byte-size 1024})
          bd2 (video/begin-decode (:pool enq1) {:sample-key k2 :now-us 1000 :deadline-us 16000})
          wait2 (video/enqueue-frame (:pool bd2) {:descriptor (sample-desc {:pts 200})
                                                  :reservation-id (:reservation-id bd2)
                                                  :completed-steps #{}
                                                  :local-bytes "FRAME-2"
                                                  :byte-size 1024
                                                  :now-us 10000
                                                  :deadline-us 16000})
          retired (video/retire-frame (:pool wait2) k1)
          retry2 (video/enqueue-frame (:pool retired) {:descriptor (sample-desc {:pts 200})
                                                       :reservation-id (:reservation-id bd2)
                                                       :completed-steps #{}
                                                       :local-bytes "FRAME-2"
                                                       :byte-size 1024
                                                       :now-us (:wait-until-us wait2)
                                                       :deadline-us 16000})
          ;; Exceeding deadline is terminal and releases the preserved reservation.
          bd3 (video/begin-decode (:pool retry2) {:sample-key [:stream/camera 9 300]
                                                  :now-us 12000 :deadline-us 16000})
          late3 (video/enqueue-frame (:pool bd3) {:descriptor (sample-desc {:pts 300})
                                                  :reservation-id (:reservation-id bd3)
                                                  :completed-steps #{}
                                                  :local-bytes "FRAME-3"
                                                  :byte-size 1024
                                                  :now-us 13000
                                                  :deadline-us 16000})]
      (is (= :ok (:status enq1)))
      (is (= :ok (:status bd2)))
      (is (= :wait (:status wait2)))
      (is (= 14000 (:wait-until-us wait2)))
      (is (= (:reservation-id bd2) (:reservation-id wait2)))
      (is (= [k2] (:in-flight (:pool wait2))))
      (is (= 1 (:active-decoders (:pool wait2))))
      (is (= :ok (:status retired)))
      (is (= [k2] (:in-flight (:pool retired))))
      (is (= :ok (:status retry2)))
      (is (= [k2] (:queue (:pool retry2))))
      (is (empty? (:in-flight (:pool retry2))))
      (is (zero? (:active-decoders (:pool retry2))))
      (is (= :refused (:status late3)))
      (is (= :deadline-exceeded (:reason late3)))
      (is (empty? (:in-flight (:pool late3))))
      (is (zero? (:active-decoders (:pool late3)))))))


(deftest request-color-facts-cannot-override-descriptor-source-facts
  (testing "conflicting request :color-facts are refused rather than silently overriding descriptor"
    (let [pool (make-pool {})
          conflict (video/enqueue-frame pool {:descriptor (sample-desc)
                                              :color-facts {:transfer :pq :primaries :bt2020}
                                              :completed-steps #{}
                                              :local-bytes "X"
                                              :byte-size 1024})
          unknown-key (video/enqueue-frame pool {:descriptor (sample-desc)
                                                 :color-facts {:bogus-fact 1}
                                                 :completed-steps #{}
                                                 :local-bytes "X"
                                                 :byte-size 1024})
          valid-delivered (video/enqueue-frame pool {:descriptor (sample-desc {:primaries :bt2020
                                                                               :matrix :bt2020
                                                                               :transfer :pq
                                                                               :pixel-format :rgba8unorm
                                                                               :range :full})
                                                     :color-facts {:delivered-space :srgb
                                                                   :delivered-transfer :srgb}
                                                     :completed-steps [:range-expand :chroma-reconstruct
                                                                       :matrix-convert :transfer-decode
                                                                       :luminance-normalize :primary-convert
                                                                       :encode-srgb]
                                                     :local-bytes "OK"
                                                     :byte-size 1024})]
      (is (= :refused (:status conflict)))
      (is (= :conflicting-color-facts (:reason conflict)))
      (is (contains? (:conflicts conflict) :transfer))
      (is (contains? (:conflicts conflict) :primaries))
      (is (empty? (:frames (:pool conflict))))
      (is (= :refused (:status unknown-key)))
      (is (= :invalid-color-facts (:reason unknown-key)))
      (is (= :ok (:status valid-delivered)))
      (is (= :pq (get-in (:pool valid-delivered) [:frames [:stream/camera 9 180180] :color-facts :transfer])))
      (is (= :srgb (get-in (:pool valid-delivered) [:frames [:stream/camera 9 180180] :color-facts :delivered-transfer]))))))


(deftest select-sample-validates-request-upfront
  (testing "invalid select-sample requests return structured :refused instead of throwing or :delayed-sample"
    (let [pool (:pool (video/enqueue-frame (make-pool {}) {:descriptor (sample-desc {:pts 100})
                                                           :completed-steps #{}
                                                           :local-bytes "100"
                                                           :byte-size 1024}))]
      (doseq [[req expected-field]
              [[{:stream :stream/camera :generation 9} :target-pts]
               [{:stream :stream/camera :generation 9 :target-pts -1} :target-pts]
               [{:stream :stream/camera :generation 9 :target-pts "100"} :target-pts]
               [{:stream nil :generation 9 :target-pts 100} :stream]
               [{:stream :lease/video-1 :generation 9 :target-pts 100} :stream]
               [{:stream :stream/camera :generation -1 :target-pts 100} :generation]
               [{:stream :stream/camera :generation "9" :target-pts 100} :generation]
               [{:stream :stream/camera :generation 9 :target-pts 100 :mode :bogus} :mode]
               [{:stream :stream/camera :generation 9 :target-pts 100 :max-age-us -5} :max-age-us]
               [{:stream :stream/camera :generation 9 :target-pts 100 :timescale 0} :timescale]]]
        (let [res (video/select-sample pool req)]
          (is (= :refused (:status res)))
          (is (= :invalid-select-request (:reason res)))
          (is (= expected-field (:field res)))))
      (let [non-map (video/select-sample pool :not-a-map)]
        (is (= :refused (:status non-map)))
        (is (= :invalid-select-request (:reason non-map)))))))
