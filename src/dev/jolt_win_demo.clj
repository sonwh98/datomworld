(ns jolt-win-demo
  "Babashka launcher for Windows Jolt + D3D12 desktop demos.
   Avoids bash and POSIX bin/jolt by invoking threaded Chez Scheme directly
   with JOLT_PWD, JOLT_HOME, JOLT_CHEZ, JOLT_WGPU_LIBRARY, and JOLT_SDL3_LIBRARY."
  (:require [babashka.fs :as fs]
            [babashka.process :as p]))


(defn- fail!
  [& parts]
  (binding [*out* *err*]
    (println "jolt-win-demo FAILED:" (apply str parts)))
  (System/exit 1))


(defn- find-chez
  []
  (or (System/getenv "JOLT_CHEZ")
      (some-> (fs/which "scheme") str)
      (when-let [local-app (System/getenv "LOCALAPPDATA")]
        (let [cand (str (fs/path local-app "mise" "installs" "chezscheme"
                                 "10.4.1" "ta6nt" "bin" "ta6nt" "scheme.exe"))]
          (when (fs/exists? cand) cand)))))


(defn -main
  [& args]
  (when (empty? args)
    (fail! "usage: bb src/dev/jolt_win_demo.clj <demo-script> [args...]"))
  (let [[script & demo-args] args
        repo (str (fs/absolutize "."))
        script-path (str (fs/absolutize script))
        jolt-home (or (System/getenv "JOLT_HOME")
                      (str (fs/path repo "build" "tools" "jolt")))
        chez (find-chez)
        wgpu-dll (or (System/getenv "JOLT_WGPU_LIBRARY")
                     (str (fs/path repo "native" "jolt-wgpu" "target" "release" "jolt_wgpu.dll")))
        sdl3-dll (or (System/getenv "JOLT_SDL3_LIBRARY")
                     (str (fs/path repo "build" "native" "windows" "jolt-win32" "jolt_win32.dll")))
        headless? (boolean (some #{"--headless"} demo-args))]
    (when-not (fs/exists? script-path)
      (fail! "demo script not found: " script-path))
    (when-not (fs/exists? (fs/path jolt-home "host" "chez" "cli.ss"))
      (fail! "Jolt checkout not found at " jolt-home " (set JOLT_HOME or clone build/tools/jolt)"))
    (when-not (and chez (fs/exists? chez))
      (fail! "threaded Chez Scheme (scheme.exe) not found (set JOLT_CHEZ or add scheme.exe to PATH)"))
    (when-not (fs/exists? wgpu-dll)
      (fail! "jolt_wgpu.dll not found at " wgpu-dll " (run cargo build --release --locked --features test-readback in native/jolt-wgpu)"))
    (when (and (not headless?) (not (fs/exists? sdl3-dll)))
      (fail! "jolt_win32.dll not found at " sdl3-dll " (build native/jolt-win32/win32_shell.c or set JOLT_SDL3_LIBRARY)"))
    (let [res (apply p/shell
                     {:dir jolt-home
                      :continue true
                      :extra-env {"JOLT_PWD" repo
                                  "JOLT_HOME" jolt-home
                                  "JOLT_CHEZ" chez
                                  "JOLT_AOT_CACHE" "0"
                                  "JOLT_WGPU_LIBRARY" wgpu-dll
                                  "JOLT_SDL3_LIBRARY" sdl3-dll}}
                     chez "--script" (str (fs/path "host" "chez" "cli.ss"))
                     "-Srepro" (if (and headless? (= (fs/file-name script) "earth_moon_headless.jolt"))
                                 "-M:jolt:earth-moon-hash"
                                 "-M:jolt")
                     script-path demo-args)]
      (System/exit (:exit res)))))


(apply -main *command-line-args*)
