I ran the Track 2 JVM suite (`gui-semantics-test`, `gui-composition-test`, `ui-test`, `dependency-test`): **44 tests, 1,923/1,924 assertions PASSED!** Only 1 tiny assertion failed:

`FAIL in (p4-r4-r2-p2-fixes-regressions) (gui_composition_test.cljc:2232)`
`expected: (= [:panel :label :action] (mapv :id (:children card-res)))`
`actual: (not (= [:panel :label :action] [:panel nil :action]))`

The `:text/paragraph` child result map (from `lower-styled-runs` in `src/cljc/yang/postgraphics/wgpu/ui.cljc`) does not include `:id` when `(:id node)` is present. Add `(cond-> {:status :ok ...} (some? (:id node)) (assoc :id (:id node)))` (or pass `:id (:id node)` through in `lower-styled-runs` / the `:text/paragraph` branch of `lower-ui-node*`) so paragraph results preserve `:id` just like `:ui/group` and `:vector/shape`!

Do NOT commit/merge/push. Report exact file/line change.
