;; iOS recordings are derived by the shared proven scene encoder; the portrait
;; camera and ROTATION_0 framing are identical to the Android application.
(binding [*command-line-args* (cons "build/ios-app/assets" (rest *command-line-args*))]
  (load-file "tools/earth-moon-app/encode.clj"))
