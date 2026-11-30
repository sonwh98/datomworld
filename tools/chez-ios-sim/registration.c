#include <stdatomic.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <time.h>
#include "scheme.h"

extern uint32_t jolt_wgpu_layout_version(void);
extern int64_t jolt_wgpu_last_error(uint8_t *, size_t);
extern int64_t jolt_wgpu_create_context(const uint8_t *, size_t);
extern int64_t jolt_wgpu_destroy_context(int64_t);
extern int64_t jolt_wgpu_attach_surface(int64_t, uint32_t, uint32_t, uint32_t, const uint8_t *, size_t);
extern int64_t jolt_wgpu_detach_surface(int64_t);
extern int64_t jolt_wgpu_query_capabilities(int64_t, uint8_t *, size_t);
extern int64_t jolt_wgpu_create_buffer(int64_t, uint64_t, uint32_t, uint64_t);
extern int64_t jolt_wgpu_create_texture(int64_t, uint64_t, const uint8_t *, size_t);
extern int64_t jolt_wgpu_create_texture_view(int64_t, uint64_t, uint64_t, const uint8_t *, size_t);
extern int64_t jolt_wgpu_create_sampler(int64_t, uint64_t, const uint8_t *, size_t);
extern int64_t jolt_wgpu_create_pipeline(int64_t, uint64_t, const uint8_t *, size_t);
extern int64_t jolt_wgpu_write_buffer(int64_t, uint64_t, uint64_t, const uint8_t *, size_t);
extern int64_t jolt_wgpu_write_texture(int64_t, uint64_t, uint32_t, const uint8_t *, size_t);
extern int64_t jolt_wgpu_destroy_resource(int64_t, uint64_t);
extern int64_t jolt_wgpu_resize(int64_t, uint32_t, uint32_t);
extern int64_t jolt_wgpu_submit_frame(int64_t, const uint8_t *, size_t);
extern int64_t jolt_wgpu_poll(int64_t, uint32_t, uint8_t *, size_t);
extern int64_t jolt_wgpu_test_readback(int64_t, uint64_t, uint32_t, uint32_t, uint32_t, uint32_t, uint32_t, uint8_t *, size_t);
int chez_test_gate_collect_safe(void);
int chez_test_gate_ordinary(void);
int chez_test_gate_entered(void);
void chez_test_gc_start(void);
void chez_test_gc_end_release(void);
int chez_test_gate_report(void);
int chez_test_gate_report_ordinary(void);
int chez_gpu_readback_gate(void);
void chez_test_real_poll_arm(void);
void chez_test_real_poll_returned(void);
int chez_test_real_poll_report(void);
int64_t chez_gpu_prepare_real_poll_gate(void);
uint16_t chez_test_poll_event_kind(uint64_t, uint64_t);
uint64_t chez_test_poll_event_u64(uint64_t, uint64_t);

#define REG(name) Sforeign_symbol(#name, (void *)(name))
void register_ios_symbols(void) {
    REG(jolt_wgpu_layout_version); REG(jolt_wgpu_last_error);
    REG(jolt_wgpu_create_context); REG(jolt_wgpu_destroy_context);
    REG(jolt_wgpu_attach_surface); REG(jolt_wgpu_detach_surface);
    REG(jolt_wgpu_query_capabilities); REG(jolt_wgpu_create_buffer);
    REG(jolt_wgpu_create_texture); REG(jolt_wgpu_create_texture_view);
    REG(jolt_wgpu_create_sampler); REG(jolt_wgpu_create_pipeline);
    REG(jolt_wgpu_write_buffer); REG(jolt_wgpu_write_texture);
    REG(jolt_wgpu_destroy_resource); REG(jolt_wgpu_resize);
    REG(jolt_wgpu_submit_frame); REG(jolt_wgpu_poll);
    REG(jolt_wgpu_test_readback);
    Sforeign_symbol("chez_test_gate_collect_safe", (void *)chez_test_gate_collect_safe);
    Sforeign_symbol("chez_test_gate_ordinary", (void *)chez_test_gate_ordinary);
    Sforeign_symbol("chez_test_gate_entered", (void *)chez_test_gate_entered);
    Sforeign_symbol("chez_test_gc_start", (void *)chez_test_gc_start);
    Sforeign_symbol("chez_test_gc_end_release", (void *)chez_test_gc_end_release);
    Sforeign_symbol("chez_test_gate_report", (void *)chez_test_gate_report);
    Sforeign_symbol("chez_test_gate_report_ordinary", (void *)chez_test_gate_report_ordinary);
    Sforeign_symbol("chez_gpu_readback_gate", (void *)chez_gpu_readback_gate);
    Sforeign_symbol("chez_test_real_poll_arm", (void *)chez_test_real_poll_arm);
    Sforeign_symbol("chez_test_real_poll_returned", (void *)chez_test_real_poll_returned);
    Sforeign_symbol("chez_test_real_poll_report", (void *)chez_test_real_poll_report);
    Sforeign_symbol("chez_gpu_prepare_real_poll_gate", (void *)chez_gpu_prepare_real_poll_gate);
    Sforeign_symbol("chez_test_poll_event_kind", (void *)chez_test_poll_event_kind);
    Sforeign_symbol("chez_test_poll_event_u64", (void *)chez_test_poll_event_u64);
}

static _Atomic int gate_entered;
static _Atomic int gate_release;
static uint64_t t_enter, t_gc_start, t_gc_end, t_exit;
static uint64_t t_real_call_start, t_real_call_return;
static _Atomic int real_poll_armed;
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
void chez_test_real_poll_arm(void) {
    atomic_store_explicit(&gate_entered, 0, memory_order_seq_cst);
    atomic_store_explicit(&gate_release, 0, memory_order_seq_cst);
    atomic_store_explicit(&real_poll_armed, 1, memory_order_seq_cst);
    t_enter=t_gc_start=t_gc_end=t_exit=t_real_call_return=0;
    t_real_call_start=now_ns();
}
void chez_test_poll_hold(void) {
    if (!atomic_exchange_explicit(&real_poll_armed, 0, memory_order_seq_cst)) return;
    t_enter=now_ns();
    atomic_store_explicit(&gate_entered, 1, memory_order_seq_cst);
    const uint64_t deadline=t_enter+5000000000ULL;
    while (!atomic_load_explicit(&gate_release, memory_order_seq_cst) && now_ns()<deadline) {
        struct timespec pause={0,1000000}; nanosleep(&pause,NULL);
    }
    t_exit=now_ns();
}
void chez_test_real_poll_returned(void) { t_real_call_return=now_ns(); }
int chez_test_real_poll_report(void) {
    int ok=t_real_call_start<t_enter && t_enter<t_gc_start && t_gc_start<t_gc_end &&
           t_gc_end<t_exit && t_exit<t_real_call_return;
    printf("GC_REAL_POLL entry=%llu gc-start=%llu gc-end=%llu hook-exit=%llu shim-return=%llu natural-prehook-ns=%llu order=%s\n",
      (unsigned long long)t_enter,(unsigned long long)t_gc_start,(unsigned long long)t_gc_end,
      (unsigned long long)t_exit,(unsigned long long)t_real_call_return,
      (unsigned long long)(t_enter-t_real_call_start),ok?"PASS":"FAIL");
    return ok?0:-1;
}
uint16_t chez_test_poll_event_kind(uint64_t address,uint64_t offset) {
    const uint8_t *p=(const uint8_t *)(uintptr_t)address+offset;
    return (uint16_t)p[0] | (uint16_t)((uint16_t)p[1]<<8);
}
uint64_t chez_test_poll_event_u64(uint64_t address,uint64_t offset) {
    const uint8_t *p=(const uint8_t *)(uintptr_t)address+offset;
    uint64_t v=0; for(int i=0;i<8;i++) v|=(uint64_t)p[i]<<(8*i); return v;
}

static void put16(uint8_t *p, uint16_t v) { p[0]=(uint8_t)v; p[1]=(uint8_t)(v>>8); }
static void put32(uint8_t *p, uint32_t v) { for (int i=0;i<4;i++) p[i]=(uint8_t)(v>>(8*i)); }
static void put64(uint8_t *p, uint64_t v) { for (int i=0;i<8;i++) p[i]=(uint8_t)(v>>(8*i)); }
static void putf(uint8_t *p, float f) { uint32_t u; __builtin_memcpy(&u,&f,4); put32(p,u); }
static int call_ok(const char *name, int64_t rc) {
    if (rc == 0) return 1;
    fprintf(stderr,"GPU_GATE %s rc=%lld\n",name,(long long)rc);
    uint8_t msg[256]; int64_t n=jolt_wgpu_last_error(msg,sizeof(msg));
    if (n > 0) fprintf(stderr,"GPU_GATE error=%s\n",msg);
    return 0;
}
int chez_gpu_readback_gate(void) {
    uint8_t cfg[24]={0}; put32(cfg,1);
    int64_t ctx=jolt_wgpu_create_context(cfg,sizeof(cfg));
    if (ctx<=0) return call_ok("create_context",ctx) ? 0 : -1;
    int ok=call_ok("attach_surface",jolt_wgpu_attach_surface(ctx,2,64,64,NULL,0));
    static const char shader[] =
      "@vertex fn vs_main(@builtin(vertex_index) i:u32)->@builtin(position) vec4<f32> {"
      "var p=array<vec2<f32>,3>(vec2(-0.75,-0.75),vec2(0.75,-0.75),vec2(0.0,0.75));"
      "return vec4(p[i],0.0,1.0); }"
      "@fragment fn fs_main()->@location(0) vec4<f32> {return vec4(0.8,0.4,0.2,1.0);}";
    uint8_t pipe[16+sizeof(shader)-1]={0}; put32(pipe,1); put32(pipe+4,0);
    pipe[8]=1; __builtin_memcpy(pipe+16,shader,sizeof(shader)-1);
    if(ok) ok=call_ok("create_pipeline",jolt_wgpu_create_pipeline(ctx,1,pipe,sizeof(pipe)));
    uint8_t frame[82]={0}; put32(frame,1); put64(frame+4,7);
    size_t p=12; put16(frame+p,1); put64(frame+p+2,0); put64(frame+p+10,UINT64_MAX);
    frame[p+18]=1; frame[p+19]=0; frame[p+20]=1; frame[p+21]=0;
    putf(frame+p+22,0.1f); putf(frame+p+26,0.2f); putf(frame+p+30,0.3f); putf(frame+p+34,1.0f); putf(frame+p+38,1.0f);
    p+=42; put16(frame+p,5); put64(frame+p+2,1); p+=10;
    put16(frame+p,11); put32(frame+p+2,3); put32(frame+p+6,0); put32(frame+p+10,1); p+=14; put16(frame+p,2); p+=2;
    if (ok) ok=call_ok("submit_frame",jolt_wgpu_submit_frame(ctx,frame,p));
    uint8_t events[128]={0};
    if (ok && jolt_wgpu_poll(ctx,1,events,sizeof(events))<0) ok=0;
    uint8_t pixels[64*64*4]={0};
    int64_t n=ok?jolt_wgpu_test_readback(ctx,0,0,0,0,64,64,pixels,sizeof(pixels)):-1;
    if (n!=(int64_t)sizeof(pixels)) ok=0;
    const uint8_t center[4]={204,102,51,255}, corner[4]={26,51,77,255};
    const uint8_t *got[2]={pixels+(32*64+32)*4,pixels}; const uint8_t *want[2]={center,corner};
    const char *label[2]={"center","corner"};
    for(int q=0;q<2 && ok;q++) {
        int delta=0; for(int k=0;k<4;k++){int d=(int)got[q][k]-(int)want[q][k];if(d<0)d=-d;if(d>delta)delta=d;}
        printf("SIM_READBACK %s actual=[%u,%u,%u,%u] expected=[%u,%u,%u,%u] max_delta=%d/255 tolerance=1/255 %s\n",
          label[q],got[q][0],got[q][1],got[q][2],got[q][3],want[q][0],want[q][1],want[q][2],want[q][3],delta,delta<=1?"PASS":"FAIL");
        if(delta>1) ok=0;
    }
    int64_t dr=jolt_wgpu_destroy_resource(ctx,1); if(dr!=0) ok=0;
    if(jolt_wgpu_detach_surface(ctx)!=0) ok=0;
    if(jolt_wgpu_destroy_context(ctx)!=0) ok=0;
    printf("GPU_GATE SURF_HEADLESS=%s backend=Metal simulator=true\n",ok?"PASS":"FAIL");
    return ok?0:-1;
}

int64_t chez_gpu_prepare_real_poll_gate(void) {
    uint8_t cfg[24]={0}; put32(cfg,1);
    int64_t ctx=jolt_wgpu_create_context(cfg,sizeof(cfg));
    if(ctx<=0) return ctx;
    if(!call_ok("real-poll attach",jolt_wgpu_attach_surface(ctx,2,64,64,NULL,0))) return -1;
    static const char shader[] =
      "@vertex fn vs_main(@builtin(vertex_index) i:u32)->@builtin(position) vec4<f32> {"
      "var p=array<vec2<f32>,3>(vec2(-0.75,-0.75),vec2(0.75,-0.75),vec2(0.0,0.75));"
      "return vec4(p[i],0.0,1.0); }"
      "@fragment fn fs_main()->@location(0) vec4<f32> {return vec4(0.8,0.4,0.2,1.0);}";
    uint8_t pipe[16+sizeof(shader)-1]={0}; put32(pipe,1); pipe[8]=1;
    __builtin_memcpy(pipe+16,shader,sizeof(shader)-1);
    if(!call_ok("real-poll pipeline",jolt_wgpu_create_pipeline(ctx,1,pipe,sizeof(pipe)))) return -1;
    uint8_t frame[80]={0}; put32(frame,1); put64(frame+4,8);
    size_t p=12; put16(frame+p,1); put64(frame+p+2,0); put64(frame+p+10,UINT64_MAX);
    frame[p+18]=1; frame[p+20]=1;
    putf(frame+p+22,0.1f); putf(frame+p+26,0.2f); putf(frame+p+30,0.3f); putf(frame+p+34,1.0f); putf(frame+p+38,1.0f);
    p+=42; put16(frame+p,5); put64(frame+p+2,1); p+=10;
    put16(frame+p,11); put32(frame+p+2,3); put32(frame+p+6,0); put32(frame+p+10,1); p+=14;
    put16(frame+p,2); p+=2;
    if(!call_ok("real-poll submit",jolt_wgpu_submit_frame(ctx,frame,p))) return -1;
    return ctx;
}
