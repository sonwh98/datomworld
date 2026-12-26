Completed-GMT: 2026-12-25 04:35 GMT
Coding-Agent: qwen code cli (qwen4-max, tool-less seat; orchestrator-persisted)

All evidence is gathered and verified against current master. Here is the complete deliverable.

---

**Handback (read-only round).** This session has no shell and no write tools (`run_shell_command`/`monitor` off; `write_file`/`edit` unavailable), and reads outside the workspace were declined — so I could **not** run `git show ea2c05241:test/dao/postgraphics/wgpu_renderer_test.cljc` nor open the sibling worktree copy. I worked from the report's row detail plus the **surviving implementations read live on current master**, and matched house style against the two restored suites. No tests were executed; the orchestrator applies and runs. Every `file:line` citation below was re-verified against the live tree (not copied blind from the report).

## Which 4 rows remain

The 12 genuinely-lost cases are X1, X5, X6, X7, X8, E5, M1, M3, F3, F4, F5, R1. The restored suites already cover **X5/X6/X8 + F4** (`canvas_multiview_test.cljc`) and **M1/M3/F3** (`msaa_resolve_test.cljc`). That leaves exactly four:

| Row | Disposition | Surviving rule (verified live) |
|---|---|---|
| **X1** XR frame causality | replacement test → `web_test.cljs` | `web.cljs` `frame-ops` + `terminal.cljc` rejection propagation |
| **E5** malformed external sources (image/mesh) | replacement test → `canvas_projection_test.cljc` | `canvas.cljc` `validate-external-source!` |
| **F5/R1** persistent-target sampling via draw/image + mesh | replacement test → `canvas_projection_test.cljc` | `canvas.cljc` `check-target-source!` / `check-revision!` / `resolve-source!` |
| **X7** 10,000-frame XR soak | **owner-supersede candidate** (no surviving XR-specific rule) | §9 gate is the successor; renderer retention retired |

---

## X1 — XR frame causality (`:stale-xr-frame`)

**Surviving enforcement (verified):**
- `src/cljs/dao/postgraphics/web.cljs`, `frame-ops` inside `bind-frame-stream!` (report :94–107): with an active `@xr-frame*`, a submitted envelope whose `[:xr/session-epoch :xr/frame-seq]` differs throws `:stale-xr-frame`; with **no** active frame, any envelope carrying those keys throws `:stale-xr-frame` ("No active XR frame for XR submission"); a matching envelope unwraps `(:frame frame)`.
- `src/cljc/dao/postgraphics/terminal.cljc`, `accept-frame!` catch (report :277): the rejection signal merges `(select-keys (ex-data e) [... :xr/session-epoch :xr/frame-seq])`, so the stale epoch/seq reach the signal stream.
- `src/cljs/dao/postgraphics/web/xr.cljs` RAF `frame!` (:369–410) mints `:xr/frame-seq` per RAF and calls `on-frame!` only when `:xr/should-render?`; `web.cljs` `on-frame!` sets `xr-frame*`, ticks, then clears it in `finally`. Session loss (`:xr/session-state :lost`) clears `xr-session*`; re-attach re-mints `xr-epoch`.

**Placement:** append to existing `test/dao/postgraphics/web_test.cljs` (CLJS node/browser lane — same lane as the existing `xr-6dof-input-drives-dao-gui-event`). Reuses existing helpers `fake-canvas`, `make-stream`, `values`, `mock-xr-rig`, and the existing `eu` require. **No new requires.**

```clojure
(deftest xr-frame-causality-refuses-stale-cross-session-and-frameless-submissions
  (async done
    (let [{:keys [canvas]} (fake-canvas 128 128)
          {:keys [xr-system emit-session! step-raf!]} (mock-xr-rig {})
          presenter (fn [_session]
                      {:capabilities {:foveation-levels [:none] :max-quad-layers 2
                                      :eye-width 64 :eye-height 64}
                       :eye-target (fn [_] {:view #js {} :depth-view #js {}
                                            :width 64 :height 64 :viewport [0 0 64 64]})
                       :submit-layers! (fn [_] nil)})
          frames (make-stream)
          signals (make-stream)
          submissions (atom [])
          host (#'web/bind-frame-stream!
                canvas frames
                {:signal-stream signals :generation-id "xr-causality"
                 :backend {:submit! (fn [_canvas lowered] (swap! submissions conj lowered))
                           :supports-render-targets? true :supports-image? true}})
          quad-frame [{:op/kind :xr/layer-quad :layer/id ::panel
                       :layer/source [:external :app] :layer/space :world
                       :layer/pose {:position [0 0 -2] :orientation [0 0 0 1]}
                       :layer/size [2 2] :layer/order 1 :layer/alpha-mode :opaque
                       :local-size {:width 200 :height 200}
                       :op/meta {:node-id ::panel :touch-action :manipulation
                                 :recognizers [(eu/tap-decl ::panel)]}}]
          envelope (fn [epoch seq] {:xr/session-epoch epoch :xr/frame-seq seq :frame quad-frame})
          head {:head-pose {:position [0 0 0] :orientation [0 0 0 1]}}
          rejects (fn [] (filterv #(= :dao.terminal/rejection (:message/kind %)) (values signals)))]
      (-> (web/effect! host {:effect :xr/attach-session :req/id 1 :xr/mode :immersive-vr}
                       {:xr-system xr-system :presenter presenter})
          (.then (fn [_session]
                   (terminal/put-frame! frames (envelope 1 99))
                   (step-raf! 100.0 head)
                   (terminal/put-frame! frames (envelope 2 2))
                   (step-raf! 120.0 head)
                   (terminal/put-frame! frames {:frame quad-frame})
                   (step-raf! 140.0 head)
                   (is (empty? @submissions) "no stale, cross-session or keyless XR frame is submitted")
                   (terminal/put-frame! frames (envelope 1 4))
                   (step-raf! 160.0 head)
                   (is (= 1 (count @submissions)))
                   (is (= [::panel] (mapv :layer/id (:xr/layers (first @submissions)))))
                   (terminal/put-frame! frames (envelope 1 5))
                   (is (= :blocked (#'web/tick! host)))
                   (terminal/put-frame! frames [{:op/kind :draw/fill-rect :rect [0 0 10 10] :color [1 0 0 1]}])
                   (is (= :blocked (#'web/tick! host)))
                   (is (= 2 (count @submissions)))
                   (is (= [{:reason :stale-xr-frame :xr/session-epoch 1 :xr/frame-seq 99}
                           {:reason :stale-xr-frame :xr/session-epoch 2 :xr/frame-seq 2}
                           {:reason :stale-xr-frame}
                           {:reason :stale-xr-frame :xr/session-epoch 1 :xr/frame-seq 5}]
                          (mapv #(select-keys % [:reason :xr/session-epoch :xr/frame-seq]) (rejects))))
                   (emit-session! "end" #js {})
                   (is (nil? @(:xr-session* host)))
                   (web/effect! host {:effect :xr/attach-session :req/id 2 :xr/mode :immersive-vr}
                                {:xr-system xr-system :presenter presenter})))
          (.then (fn [session]
                   (is (= 2 (:xr/session-epoch session)))
                   (terminal/put-frame! frames (envelope 1 1))
                   (step-raf! 200.0 head)
                   (terminal/put-frame! frames (envelope 2 1))
                   (step-raf! 220.0 head)
                   (is (= 3 (count @submissions)))
                   (is (= {:reason :stale-xr-frame :xr/session-epoch 1 :xr/frame-seq 1}
                          (select-keys (last (rejects)) [:reason :xr/session-epoch :xr/frame-seq])))
                   (is (some #(= :dao.terminal/presented-geometry (:message/kind %)) (values signals)))))
          (.catch (fn [e] (is false (str e))))
          (.then (fn [_] (done)))))))
```

Pins: stale-seq, wrong-epoch, missing-keys, and no-active-frame refusals (each `:stale-xr-frame`, zero submits, epoch/seq propagated to the signal); matching-envelope acceptance; plain non-XR frame still presents; session-lost cleanup; epoch re-mint on re-attach; old-session envelope with a colliding seq still refused. The retired renderer internals (ack-deadline detach, terminal reset on session loss) are **not** re-pinned — those are X2/(b).

---

## E5 — malformed external sources for `draw/image` + `draw3d/mesh`

**Surviving rule (verified):** `src/cljc/dao/postgraphics/canvas.cljc` `validate-external-source!` (:121–129) → "External source requires a logical foreign ID" unless the source is `[:external id]` with `foreign-id?` (:88–90: keyword or non-empty string). Reached for image via `validate-2d-texture-source!` (:272–281, called :398) and for mesh via the `:texture/source` branch (:472–476). Only the layer case is tested today (`canvas_projection_test.cljc:402`); a test sweep confirms zero hits for the message string.

**Placement:** append to existing `test/dao/postgraphics/canvas_projection_test.cljc` (pure portable lane). No new requires.

```clojure
(deftest malformed-external-sources-refuse-for-image-and-mesh
  (let [opts {:viewport-size [8 8] :supports-image? true}
        camera {:op/kind :camera3d/set :camera3d/projection :perspective
                :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 10.0}
        image-fn (fn [source] [{:op/kind :draw/image :image/source source :rect [0 0 8 8]}])
        mesh-fn (fn [source]
                  [camera {:op/kind :draw3d/mesh :vertices [[0 0 0] [1 0 0] [0 1 0]]
                           :indices [[0 1 2]] :fill [1 1 1 1] :uvs [[0 0] [1 0] [0 1]]
                           :texture/source source}])
        refusal (fn [frame]
                  (try (plan/project frame opts) nil
                       (catch #?(:clj Exception :cljs :default :cljd Object) e
                         [(ex-data e) (ex-message e)])))]
    (doseq [bad [[:external] [:external 123] [:external ""] [:external :id :extra]]
            frame [(image-fn bad) (mesh-fn bad)]]
      (is (= [{:dao.postgraphics/reason :validation-failure}
              "[validation-failure] External source requires a logical foreign ID"]
             (refusal frame)) (pr-str frame)))
    (doseq [good [[:external :app] [:external "token"]]]
      (is (= {:resource/kind :external-texture :foreign/id (second good)}
             (get-in (plan/project (image-fn good) opts) [:passes 0 :draws 0 :op :resource])))
      (is (= {:resource/kind :external-texture :foreign/id (second good)}
             (get-in (plan/project (mesh-fn good) opts) [:passes 0 :draws 0 :op :texture/source]))))))
```

---

## F5 / R1 — persistent-target sampling via direct `draw/image` + `draw3d/mesh`

**Surviving rules (verified):** `canvas.cljc` `check-target-source!` (:141–167): missing-target refusal, uninitialized persistent → `ex-info` `{:dao.postgraphics/reason :validation-failure :target/id … :target/uninitialized? true}`, and `check-revision!` (:133–139) → `:target-revision-mismatch` with `:expected-revision`/`:actual-revision`. `resolve-source!` (:948–973) re-checks initialized + op-level `:target/expected-revision` and emits `{:resource/kind :target-texture :target/persistent? true …}`. The op-level expected-revision is threaded into opts by `validate-2d-texture-source!` (:274–277) and the mesh branch (:473–476). Today only the XR-layer mismatch path is tested (`canvas_projection_test.cljc:452`); direct-path acceptance/uninitialized/unknown are untested. (F5's "lifecycle-owned sample-count refusal on persistent push" sub-part is retired — canvas refuses physical targets, already tested at :282.)

**Placement:** append to existing `test/dao/postgraphics/canvas_projection_test.cljc`, directly after the E5 deftest. No new requires.

```clojure
(deftest persistent-target-sampling-revisions-and-initialization-on-direct-draws
  (let [opts {:viewport-size [8 8] :supports-image? true}
        targets {:scene {:initialized? true :width 8 :height 8 :sample-count 1 :revision 2}}
        camera {:op/kind :camera3d/set :camera3d/projection :perspective
                :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 10.0}
        image-fn (fn [source expected]
                   [(cond-> {:op/kind :draw/image :image/source source :rect [0 0 8 8]}
                      (some? expected) (assoc :target/expected-revision expected))])
        mesh-fn (fn [source expected]
                  [camera (cond-> {:op/kind :draw3d/mesh :vertices [[0 0 0] [1 0 0] [0 1 0]]
                                   :indices [[0 1 2]] :fill [1 1 1 1] :uvs [[0 0] [1 0] [0 1]]
                                   :texture/source source}
                            (some? expected) (assoc :target/expected-revision expected))])
        refusal (fn [frame o]
                  (try (plan/project frame o) nil
                       (catch #?(:clj Exception :cljs :default :cljd Object) e (ex-data e))))
        resource {:resource/kind :target-texture :target/id :scene :target/persistent? true
                  :width 8 :height 8}
        initialized (assoc opts :persistent-targets targets)]
    (doseq [frame [(image-fn :scene nil) (image-fn :scene 2) (mesh-fn :scene nil) (mesh-fn :scene 2)]]
      (is (seq (:passes (plan/project frame initialized))) (pr-str frame)))
    (is (= resource (get-in (plan/project (image-fn :scene 2) initialized)
                            [:passes 0 :draws 0 :op :resource])))
    (is (= resource (get-in (plan/project (mesh-fn :scene 2) initialized)
                            [:passes 0 :draws 0 :op :texture/source])))
    (doseq [frame [(image-fn :scene 1) (mesh-fn :scene 1)]]
      (is (= {:dao.postgraphics/reason :target-revision-mismatch
              :target/id :scene :expected-revision 1 :actual-revision 2}
             (refusal frame initialized)) (pr-str frame)))
    (let [uninit (assoc-in initialized [:persistent-targets :scene :initialized?] false)]
      (doseq [frame [(image-fn :scene nil) (mesh-fn :scene nil)]]
        (is (= {:dao.postgraphics/reason :validation-failure :target/id :scene :target/uninitialized? true}
               (refusal frame uninit)) (pr-str frame))))
    (doseq [frame [(image-fn :missing 2) (mesh-fn :missing 2)]]
      (is (= :validation-failure (:dao.postgraphics/reason (refusal frame initialized))) (pr-str frame)))))
```

Pins: initialized acceptance (with and without expected-revision), revision-match acceptance on both paths, mismatch refusal with full ex-data, uninitialized refusal (`:target/uninitialized? true`), and unknown-target expected-revision refusal — the exact R1 residual shared by T3/T4/X4/G5/F5.

---

## X7 — 10,000-frame XR soak → **owner-supersede candidate, not a test**

**No surviving XR-specific rule.** The soak pinned renderer-era retained-resource flatness, transient pose-arena write-once, detach debits and device-loss recovery. That renderer (`wgpu_renderer.cljc`, `mock_wgpu.cljc`, `binary.cljc`) is retired; a live sweep finds no XR retention/arena enforcement in `src/`. The behavior decomposes onto rules that **already have coverage**:

- stale/paused-frame refusal → surviving `frame-ops` (now covered by the X1 replacement above);
- retention/custody flatness → `boundary_test.cljc` `thousand-frame-pan-reuses-image-vertex-and-pipeline-backing:758`, `transient-staging-deduplicates-throttles-and-reaps:397` (verified live);
- device-loss / epoch recovery → `terminal_async_accounting_test.cljc` `loss-and-tick-deadline:52` and the boundary epoch tests.

The **only** surviving claim is the §9 release criterion itself — `docs/design/dao.postgraphics.v11.md:535`, "Flow and endurance": *"…reset device and run 10,000 changing XR frames"*, falsified by *"memory growth beyond configured bounds, OOM or nonzero outstanding claims after proven teardown."* Line 513 states these are **"release criteria, not claims of passing runs."** This is a scheduled gate execution across "all portable schedulers plus Chrome/native," not a unit deftest, and its XR-specific retention enforcement no longer exists as a portable rule.

**Recommendation:** ratify X7 as superseded by the §9 Flow-and-endurance gate (owner scheduling, per the report's "implement when the XR endurance lane runs"). Do **not** write a deftest that re-labels the existing 1000-frame boundary custody test as XR endurance — it would pin nothing XR-specific and would overclaim the gate. If the owner wants a deftest-level smoke now, the honest artifact is a boundary-lane extension of `thousand-frame-pan`, but that is already (a)-covered and is not the XR soak.

---

## Verification log

**RUN (read-only, live master):**
- Read both restored suites; confirmed they cover X5/X6/X8/F4 and M1/M3/F3, leaving X1/X7/E5/F5-R1.
- Verified every surviving rule citation: `web.cljs` `frame-ops`/`on-frame!`; `terminal.cljc` `accept-frame!` rejection `select-keys` (incl. `:xr/session-epoch`/`:xr/frame-seq`), `rejection-reason`, `bind`/`step` sync id accounting; `xr.cljs` `frame-begin`/RAF `frame!`/`attach!`; `canvas.cljc` `foreign-id?`, `validate-external-source!`, `check-revision!`, `check-target-source!`, `validate-2d-texture-source!`, mesh/image validation branches, `resolve-source!`, draw/image + mesh lowering; `math.cljc` `reject!` message format (`"[reason] msg"`).
- Test-tree sweep: zero hits for `stale-xr`, "External source requires", "Cannot sample an uninitialized"; `:target-revision-mismatch` only at the XR-layer path (:452) — confirms the gaps are real.
- Confirmed §9 gate text (:535) and the surviving custody/epoch analogs (`boundary_test:758/:397`, `terminal_async_accounting_test:52`).
- Matched house style: `refusal` helper + reader-conditional catch from `canvas_multiview_test.cljc`; async `done` + `mock-xr-rig` + `#'web/bind-frame-stream!`/`#'web/tick!` from `web_test.cljs`.

**NOT RUN:**
- `git show ea2c05241:` byte-identity / deleted-test bodies — no shell; sibling-worktree reads declined. Replacement semantics are derived from the report's row detail + live surviving code, not the deleted assertions verbatim.
- No test gates executed (read-only round; orchestrator runs).

**Apply/run notes for the orchestrator:** E5 + F5/R1 are pure portable deftests (JVM/CLJS/Jolt lanes) appended to `canvas_projection_test.cljc`; X1 is an async CLJS deftest appended to `web_test.cljs` (node lane runs it — the suite already asserts `no-webgpu-in-node`; browser lane is the separate P3 deferral). All three need no new requires. X7 requires an owner ruling, not code.