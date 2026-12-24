#include <stdatomic.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <time.h>
#include "scheme.h"

#include "../../ios/Native/jolt_wgpu_abi.h"
int chez_test_gate_collect_safe(void);
int chez_test_gate_ordinary(void);
int chez_test_gate_entered(void);
void chez_test_gc_start(void);
void chez_test_gc_end_release(void);
int chez_test_gate_report(void);
int chez_test_gate_report_ordinary(void);
#define REG(name) Sforeign_symbol(#name, (void *)(name))
void register_ios_symbols(void) {
    REG(jolt_wgpu_abi_version);
    REG(jolt_wgpu_attach_surface);
    REG(jolt_wgpu_close);
    REG(jolt_wgpu_detach_surface);
    REG(jolt_wgpu_last_error);
    REG(jolt_wgpu_open);
    REG(jolt_wgpu_poll_facts);
    REG(jolt_wgpu_submit_batch);
    Sforeign_symbol("chez_test_gate_collect_safe", (void *)chez_test_gate_collect_safe);
    Sforeign_symbol("chez_test_gate_ordinary", (void *)chez_test_gate_ordinary);
    Sforeign_symbol("chez_test_gate_entered", (void *)chez_test_gate_entered);
    Sforeign_symbol("chez_test_gc_start", (void *)chez_test_gc_start);
    Sforeign_symbol("chez_test_gc_end_release", (void *)chez_test_gc_end_release);
    Sforeign_symbol("chez_test_gate_report", (void *)chez_test_gate_report);
    Sforeign_symbol("chez_test_gate_report_ordinary", (void *)chez_test_gate_report_ordinary);
}

static _Atomic int gate_entered;
static _Atomic int gate_release;
static uint64_t t_enter, t_gc_start, t_gc_end, t_exit;
static uint64_t now_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;
}
int chez_test_gate_entered(void) { return atomic_load_explicit(&gate_entered, memory_order_seq_cst); }
void chez_test_gc_start(void) { t_gc_start = now_ns(); }
void chez_test_gc_end_release(void) {
    t_gc_end = now_ns();
    atomic_store_explicit(&gate_release, 1, memory_order_seq_cst);
}
static int gate(unsigned timeout_ms, int collect_safe) {
    atomic_store_explicit(&gate_entered, 0, memory_order_seq_cst);
    atomic_store_explicit(&gate_release, 0, memory_order_seq_cst);
    t_gc_start = 0;
    t_gc_end = 0;
    t_enter = now_ns();
    atomic_store_explicit(&gate_entered, 1, memory_order_seq_cst);
    const uint64_t deadline = t_enter + (uint64_t)timeout_ms * 1000000ULL;
    while ((collect_safe && !atomic_load_explicit(&gate_release, memory_order_seq_cst)) ||
           (!collect_safe && now_ns() < deadline)) {
        if (collect_safe && now_ns() >= deadline) break;
        struct timespec pause = {0, 1000000};
        nanosleep(&pause, NULL);
    }
    t_exit = now_ns();
    printf("GC_GATE native_enter=%llu gc_start=%llu gc_end=%llu native_exit=%llu released=%d mode=%s\n",
           (unsigned long long)t_enter, (unsigned long long)t_gc_start,
           (unsigned long long)t_gc_end, (unsigned long long)t_exit,
           atomic_load_explicit(&gate_release, memory_order_seq_cst),
           collect_safe ? "collect-safe" : "ordinary");
    fflush(stdout);
    return (collect_safe && !atomic_load_explicit(&gate_release, memory_order_seq_cst)) ? -1 : 0;
}
int chez_test_gate_collect_safe(void) { return gate(5000, 1); }
int chez_test_gate_ordinary(void) { return gate(1500, 0); }
int chez_test_gate_report(void) {
    int ok = t_enter < t_gc_start && t_gc_start < t_gc_end && t_gc_end < t_exit;
    printf("GC_ORDER collect-safe entry=%llu gc-start=%llu gc-end=%llu native-exit=%llu result=%s\n",
           (unsigned long long)t_enter,(unsigned long long)t_gc_start,
           (unsigned long long)t_gc_end,(unsigned long long)t_exit,ok?"PASS":"FAIL");
    return ok ? 0 : -1;
}
int chez_test_gate_report_ordinary(void) {
    int ok = t_enter < t_gc_start && t_gc_start < t_exit && t_exit < t_gc_end;
    printf("GC_ORDER ordinary-control entry=%llu gc-start=%llu native-exit=%llu gc-end=%llu result=%s\n",
           (unsigned long long)t_enter,(unsigned long long)t_gc_start,
           (unsigned long long)t_exit,(unsigned long long)t_gc_end,ok?"PASS":"FAIL");
    return ok ? 0 : -1;
}
