# DaoStar peer-terminal demo

From the repository root, run the demo with the Clojure CLI and JDK used by the repository.

```sh
tools/daostar-demo/run.sh
```

The runner opens the default browser at <http://127.0.0.1:8765/> on macOS or a desktop Linux host with `xdg-open`. Use `tools/daostar-demo/run.sh --no-open` to open the URL yourself. Enter an increment from 1 to 9 and press **Add**. The page and terminal show the same World revision and frozen attempt. Each accepted action prints a new plan digest and the action offset read independently by the application, HTML, GPU, and passive readers. Stop the runner with Ctrl-C.

The runner prints its artifact directory under `target/daostar-demo/`. Every revision writes the following files.

| File suffix | Contents |
| --- | --- |
| `.world.cbor` | Canonical bytes of the scoped World consumed by the two peers |
| `.plan.nwgp` | Encoded positional render batch admitted by custody. Resource definitions for buffers and textures precede it on the mock command path |
| `.readback.nwgp` | Correlated readback-ready envelope with padded RGBA8 bytes |
| `.png` | 64 × 48 image decoded from the delivered readback |
| `.edn` | World and plan identities, frozen selection, catalog derivation, correlated mock facts, and five pixel comparisons |

The HTML peer uses the vendored Datastar module and the Mode 1 `dao.star` driver. The headless peer uses the merged compiler, catalog, composer, NWGP codec, custodian, and lifecycle mock. A demo-local software executor supplies pixels for the fixture shader from the decoded command batch. The CPU oracle renders the sibling compilers’ original vertices and assets. The configured surface and cadence are synthetic. The display milestone comes from the mock.

The findings record the verified HTTP/SSE exchange, the API gaps, and the scope of the pixel claim. [Findings](../../collab/dao-postgraphics/1797385000000-engineer-daostar-peer-demo.gpt-6.2-sol.findings.md)
