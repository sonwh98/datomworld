(ns dao.star.mode2-browser-e2e-test
  (:require [clojure.data.json :as json]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.jing :as jing]
            [dao.stream.transit :as transit]
            [org.httpkit.server :as http])
  (:import [java.io File]
           [java.net ServerSocket]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.util.concurrent TimeUnit]))


(def ^:private chrome-bin
  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")


(def ^:private release-js-path
  "target/mode2-cart/js/main.js")


(defn- valid-notice-json
  []
  (let [pack-addr (jing/segment-key [:browser-e2e-pack])
        arb {:dao.stream/type :dao.stream/remote
             :dao.stream/identity :arb-e2e
             :dao.stream/channel {:dao.stream/type :dao.stream/ws
                                  :dao.stream/identity :ws-e2e}}
        req {:dao.stream/type :dao.stream/remote
             :dao.stream/identity :req-e2e
             :dao.stream/channel {:dao.stream/type :dao.stream/ws
                                  :dao.stream/identity :ws-e2e}}
        ans {:dao.stream/type :dao.stream/remote
             :dao.stream/identity :ans-e2e
             :dao.stream/channel {:dao.stream/type :dao.stream/ws
                                  :dao.stream/identity :ws-e2e}}]
    (transit/encode
      {:dao.star/address pack-addr
       :dao.star/arbitration arb
       :dao.star/content {:dao.jing/type :dao.jing/remote
                          :dao.jing/requests req
                          :dao.jing/answers ans}})))


(defn- free-port
  []
  (with-open [s (ServerSocket. 0)]
    (.getLocalPort s)))


(defn- run-cdp-driver!
  [port url]
  (let [script (str/join
                 "\n"
                 [(str "const base = 'http://127.0.0.1:" port "';")
                  "async function waitTargets() {"
                  "  for (let i = 0; i < 100; i++) {"
                  "    try {"
                  "      const r = await fetch(base + '/json/list');"
                  "      if (r.ok) { const t = await r.json(); if (t.length) return t; }"
                  "    } catch (_) {}"
                  "    await new Promise(r => setTimeout(r, 100));"
                  "  }"
                  "  throw new Error('CDP did not become ready');"
                  "}"
                  "async function main() {"
                  "  const targets = await waitTargets();"
                  "  const page = targets.find(t => t.type === 'page') || targets[0];"
                  "  const ws = new WebSocket(page.webSocketDebuggerUrl);"
                  "  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = rej; });"
                  "  let nextId = 1;"
                  "  const call = (method, params = {}) => new Promise((res, rej) => {"
                  "    const id = nextId++;"
                  "    const onMsg = (ev) => {"
                  "      const msg = JSON.parse(ev.data);"
                  "      if (msg.id === id) {"
                  "        ws.removeEventListener('message', onMsg);"
                  "        if (msg.error) rej(new Error(JSON.stringify(msg.error)));"
                  "        else res(msg.result);"
                  "      }"
                  "    };"
                  "    ws.addEventListener('message', onMsg);"
                  "    ws.send(JSON.stringify({id, method, params}));"
                  "  });"
                  "  const evalJs = async (expression) => {"
                  "    const r = await call('Runtime.evaluate', {expression, awaitPromise: true, returnByValue: true});"
                  "    return r && r.result && r.result.value;"
                  "  };"
                  "  await call('Page.enable');"
                  "  await call('Runtime.enable');"
                  (str "  await call('Page.navigate', {url: " (pr-str url) "});")
                  "  for (let i = 0; i < 60; i++) {"
                  "    const ready = await evalJs(\"Boolean(document.querySelector('#cart-app[data-occurrence]'))\");"
                  "    if (ready) break;"
                  "    await new Promise(r => setTimeout(r, 100));"
                  "  }"
                  "  await evalJs(\"document.getElementById('add-btn').click()\");"
                  "  let snap = null;"
                  "  for (let i = 0; i < 60; i++) {"
                  "    snap = await evalJs(\"JSON.stringify({qty: document.getElementById('cart-qty').textContent, mode: document.getElementById('custody-mode').textContent})\");"
                  "    if (snap && JSON.parse(snap).qty === '1') break;"
                  "    await new Promise(r => setTimeout(r, 50));"
                  "  }"
                  "  await evalJs(\"document.getElementById('hand-back-btn').click()\");"
                  "  await new Promise(r => setTimeout(r, 250));"
                  "  ws.close();"
                  "  console.log(snap);"
                  "}"
                  "main().catch(e => { console.error(e); process.exit(1); });"])
        pb (ProcessBuilder. ["node" "-e" script])
        _ (.redirectErrorStream pb true)
        proc (.start pb)
        out (slurp (.getInputStream proc))
        _ (.waitFor proc 20 TimeUnit/SECONDS)]
    {:exit (.exitValue proc) :out out}))


(deftest real-chrome-dom-and-sse-handback-round-trip
  (when (and (.exists (io/file chrome-bin))
             (.exists (io/file release-js-path)))
    (testing "real headless Chrome executes Mode 2 bundle, morphs DOM, and hands back to JVM"
      (let [handback-promise (promise)
            notice-sent? (atom false)
            handler (fn [req]
                      (case (:uri req)
                        "/" {:status 200
                             :headers {"content-type" "text/html; charset=utf-8"}
                             :body (str "<!doctype html><html><body>"
                                        "<div id=\"cart-app\"><span id=\"cart-qty\">0</span>"
                                        "<span id=\"custody-mode\">thin</span></div>"
                                        "<button id=\"add-btn\">Add</button>"
                                        "<button id=\"hand-back-btn\">Return</button>"
                                        "<script src=\"/js/mode2/main.js\"></script>"
                                        "</body></html>")}
                        "/js/mode2/main.js" {:status 200
                                             :headers {"content-type" "application/javascript"}
                                             :body (slurp release-js-path)}
                        "/mode2/notices" (http/as-channel
                                           req
                                           {:on-open (fn [ch]
                                                       (reset! notice-sent? true)
                                                       (http/send! ch
                                                                   {:status 200
                                                                    :headers {"content-type" "text/event-stream"
                                                                              "cache-control" "no-cache"}
                                                                    :body (str "event: dao-star-handoff\n"
                                                                               "data: " (valid-notice-json) "\n\n")}
                                                                   false))})
                        "/mode2/handback" (let [body (slurp (:body req))]
                                            (deliver handback-promise (json/read-str body :key-fn keyword))
                                            {:status 200 :body "ok"})
                        {:status 404 :body "not found"}))
            srv (http/run-server handler {:port 0 :legacy-return-value? false})
            http-port (http/server-port srv)
            cdp-port (free-port)
            user-dir (.toFile (Files/createTempDirectory "daostar-chrome-" (into-array FileAttribute [])))
            chrome-pb (ProcessBuilder.
                        [chrome-bin
                         "--headless"
                         "--no-sandbox"
                         "--disable-gpu"
                         "--no-first-run"
                         "--no-default-browser-check"
                         (str "--remote-debugging-port=" cdp-port)
                         (str "--user-data-dir=" (.getAbsolutePath user-dir))
                         "about:blank"])
            _ (.redirectErrorStream chrome-pb true)
            chrome-proc (.start chrome-pb)]
        (try
          (let [res (run-cdp-driver! cdp-port (str "http://127.0.0.1:" http-port "/"))
                hb (deref handback-promise 5000 nil)]
            (is (zero? (:exit res)) (:out res))
            (when (zero? (:exit res))
              (let [dom (json/read-str (last (str/split-lines (:out res))) :key-fn keyword)]
                (is (= "1" (:qty dom)))
                (is (= "fat" (:mode dom)))))
            (is (true? @notice-sent?))
            (is (= 1 (:qty hb))))
          (finally
            (.destroyForcibly chrome-proc)
            (http/server-stop! srv)
            (doseq [f (reverse (file-seq ^File user-dir))]
              (.delete ^File f))))))))
