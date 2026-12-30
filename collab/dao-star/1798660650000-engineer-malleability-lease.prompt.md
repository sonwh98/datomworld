Created-GMT: 2026-12-30 19:57:30 GMT
Created-Local: 2026-12-31 02:57:30 +07
Coding-Agent: glm
Session-ID: 895c3733-e911-4831-9423-2bc028f235c4
# Task: engineer-malleability-lease
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798660650000 | Status: active | Rationale: Implement Slice 4 (lease) of Lead System Architect API surface reduction plan (dao.star.lease 21 -> 6 public defns)

# Implementation Brief: Malleability Slice 4 — `dao.star.lease` (21 → 6 public `defn`s)

You are implementing **Slice 4 (`lease`)** of the Lead System Architect's API surface reduction plan in `/Users/sto/workspace/datomworld-malleability-lease` (branch `feat/malleability-lease`).

## Authorized File Scope
- **Modify:**
  - `src/cljc/dao/star/lease.cljc`
  - `src/cljc/dao/star/driver.cljc`
  - `src/cljc/dao/star/standalone.cljc`
  - `test/dao/star/custody_test.cljc`
  - `test/dao/star/driver_test.clj`
  - `test/dao/star/r2_test.clj`
  - `test/dao/star/r3_test.clj`
  - `test/dao/star/r4_test.clj`
  - `test/dao/star/r5_test.clj`
  - `test/dao/star/loopback_test.clj`
- **Create:**
  - `src/cljc/dao/star/lease/holder.cljc`
  - `src/cljc/dao/star/lease/grantor.cljc`
- Do NOT touch any other files.

## Exact Plan Requirements
1. **Create `src/cljc/dao/star/lease/holder.cljc`:**
   - Depends on `dao.star.lease` (shared parent; parent MUST NOT require holder).
   - Moves and exports the 11 holder operations:
     `make-agent`, `step!`, `gapped?`, `release-pending?`, `holding?`, `granted?`, `past-bound?`, `renew-if-due!`, `renew!`, `release!`, `step-remote-lineage!`.
2. **Create `src/cljc/dao/star/lease/grantor.cljc`:**
   - Depends on `dao.star.lease` (shared parent; parent MUST NOT require grantor).
   - Moves and exports the 4 grantor operations:
     `make-exchange-lease`, `exchange-lease-step!`, `make-lineage-lease`, `lineage-lease-step!`.
3. **Update `src/cljc/dao/star/lease.cljc` (21 → 6 public `defn`s):**
   - Keep the attribution constants and **exactly these 6 public `defn`s**:
     `oldest-cursor`, `drain`, `resolver`, `medium-declaration`, `facts-declaration`, `check-facts-declaration!`.
   - Zero requires of `holder` or `grantor`.
4. **Update production callers:**
   - `src/cljc/dao/star/driver.cljc`: require `dao.star.lease.holder` for holder calls; keep `oldest-cursor`, `drain`, `resolver`, `medium-declaration`, `check-facts-declaration!` on `dao.star.lease`.
   - `src/cljc/dao/star/standalone.cljc`: require `dao.star.lease.grantor` for grantor calls; keep `oldest-cursor`, `drain`, `facts-declaration` on `dao.star.lease`.
5. **Update tests (zero coverage loss):**
   - Retarget holder calls in `test/dao/star/{r2,r4,r5}_test.clj` and `test/dao/star/custody_test.cljc` to `dao.star.lease.holder`.
   - Retarget grantor calls in `test/dao/star/{driver,r2,r3,r4,loopback}_test.clj` to `dao.star.lease.grantor`.
   - In `test/dao/star/custody_test.cljc`: preserve the existing `step-remote-lineage!` assertion at its new location AND add a focused ring-backed check confirming an eligible remote custody observation renews a due held lineage while an inactive/lapsed lineage appends no renewal.

## Verification (FOREGROUND only, no backgrounding)
1. JVM: `clojure -M:test -e :slow -n dao.star.custody-test -n dao.star.driver-peer-test -n dao.star.driver-test -n dao.star.r2-test -n dao.star.r3-test -n dao.star.r4-test -n dao.star.r5-test -n dao.star.router-test -n dao.star.loopback-test`
2. Targeted CLJS/Node: `clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(dao\\.star\\.(custody|driver-peer|browser))-test$"}'` (run with `NODE_PATH=/Users/sto/workspace/datomworld/node_modules`; no untracked `node_modules` symlinks).
3. CLJD/Dart: `bb src/dev/cljd_agg.clj --only dao.star.custody-test,dao.star.driver-peer-test` (restore `.flutter-plugins-dependencies` if dirtied).
4. `git diff --check` and `git status --short`. Report exact public `defn` count in `lease.cljc` and exact test results.
