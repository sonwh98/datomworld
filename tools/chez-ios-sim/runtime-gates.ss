#!r6rs
(import (chezscheme))

(define symbols
  '("jolt_wgpu_abi_version"
    "jolt_wgpu_attach_surface"
    "jolt_wgpu_close"
    "jolt_wgpu_detach_surface"
    "jolt_wgpu_last_error"
    "jolt_wgpu_open"
    "jolt_wgpu_poll_facts"
    "jolt_wgpu_submit_batch"))
(for-each
  (lambda (name)
    (unless (foreign-entry? name) (error 'symbol-resolution "missing static symbol" name))
    (printf "SYMBOL_RESOLVED ~a via Sforeign_symbol\n" name))
  symbols)

(define (check name actual expected)
  (unless (= actual expected)
    (let ([message (make-bytevector 256)])
      (let ([n (last-error message 256)])
        (printf "SYMBOL_ERROR ~a length=~a bytes=~s\n" name n (bytevector->u8-list message))))
    (error 'symbol-abi name actual expected))
  (printf "SYMBOL_CALL ~a rc=~a expected=~a PASS\n" name actual expected))

(define version (foreign-procedure "jolt_wgpu_abi_version" () unsigned-32))
(define last-error (foreign-procedure "jolt_wgpu_last_error" (u8* unsigned-32) integer-64))
(define open-device (foreign-procedure "jolt_wgpu_open" (u8* unsigned-32 u8*) integer-64))
(define close-device (foreign-procedure "jolt_wgpu_close" (unsigned-64) integer-64))
(define poll-facts (foreign-procedure "jolt_wgpu_poll_facts" (unsigned-64 u8* unsigned-32 u8*) integer-64))
(check "ABI version" (version) 1)
(let ([descriptor (make-bytevector 24 0)] [handle (make-bytevector 8 0)]
      [facts (make-bytevector 4096 0)] [written (make-bytevector 4 0)])
  (bytevector-u8-set! descriptor 0 1)
  (check "open" (open-device descriptor 24 handle) 0)
  (let ([ctx (bytevector-u64-native-ref handle 0)])
    (dynamic-wind
      (lambda () #f)
      (lambda ()
        (unless (and (>= (poll-facts ctx facts 4096 written) 0)
                     (> (bytevector-u32-native-ref written 0) 0))
          (error 'poll "missing initial facts")))
      (lambda () (check "close" (close-device ctx) 0)))))

(define gate-safe (foreign-procedure __collect_safe "chez_test_gate_collect_safe" () integer-32))
(define gate-ordinary (foreign-procedure "chez_test_gate_ordinary" () integer-32))
(define gate-entered (foreign-procedure "chez_test_gate_entered" () integer-32))
(define gc-start (foreign-procedure "chez_test_gc_start" () void))
(define gc-end-release (foreign-procedure "chez_test_gc_end_release" () void))
(define report-safe (foreign-procedure "chez_test_gate_report" () integer-32))
(define report-ordinary (foreign-procedure "chez_test_gate_report_ordinary" () integer-32))
(define (start-collector)
  (fork-thread
    (lambda ()
             (let wait ()
               (unless (= (gate-entered) 1)
                 (sleep (make-time 'time-duration 1000000 0))
                 (wait)))
             (gc-start)
             (let retry ([n 0])
               (let ([done? (guard (e [else #f])
                              (collect (collect-maximum-generation))
                              #t)])
                 (cond [done? (gc-end-release)]
                       [(= n 4999) (error 'gc-gate "collection did not complete after native release")]
                       [else (sleep (make-time 'time-duration 1000000 0)) (retry (+ n 1))]))))))

(define (collector gate report label)
  (let ([worker (start-collector)])
    (check label (gate) 0)
    (thread-join worker)
    (check (string-append label " ordering") (report) 0)))

(collect (collect-maximum-generation))
(printf "GC_ORDER positive-control=PASS\n")
(collector gate-safe report-safe "collect-safe blocking FFI")
(collector gate-ordinary report-ordinary "ordinary blocking FFI")

(printf "IOS_SIMULATOR_GATES PASS machine-type=~a\n" (machine-type))
