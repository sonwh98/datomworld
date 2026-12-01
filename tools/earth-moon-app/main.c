// Android host-local interpreter: SDL events -> lifecycle actions, recorded
// packed resource/command data -> the unchanged 18-symbol GPU ABI.
#include <SDL3/SDL.h>
#include <SDL3/SDL_main.h>
#include <android/log.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <math.h>
#define LOG(...) __android_log_print(ANDROID_LOG_INFO,"DaoApp",__VA_ARGS__)
extern uint32_t jolt_wgpu_layout_version(void);
extern int64_t jolt_wgpu_last_error(void*,size_t);
extern int64_t jolt_wgpu_create_context(const void*,size_t);
extern int64_t jolt_wgpu_destroy_context(int64_t);
extern int64_t jolt_wgpu_attach_surface(int64_t,uint32_t,uint32_t,uint32_t,const void*,size_t);
extern int64_t jolt_wgpu_detach_surface(int64_t);
extern int64_t jolt_wgpu_query_capabilities(int64_t,void*,size_t);
extern int64_t jolt_wgpu_create_buffer(int64_t,uint64_t,uint32_t,uint64_t);
extern int64_t jolt_wgpu_write_buffer(int64_t,uint64_t,uint64_t,const void*,size_t);
extern int64_t jolt_wgpu_create_texture(int64_t,uint64_t,const void*,size_t);
extern int64_t jolt_wgpu_write_texture(int64_t,uint64_t,uint32_t,const void*,size_t);
extern int64_t jolt_wgpu_create_texture_view(int64_t,uint64_t,uint64_t,const void*,size_t);
extern int64_t jolt_wgpu_create_sampler(int64_t,uint64_t,const void*,size_t);
extern int64_t jolt_wgpu_create_pipeline(int64_t,uint64_t,const void*,size_t);
extern int64_t jolt_wgpu_submit_frame(int64_t,const void*,size_t);
extern int64_t jolt_wgpu_poll(int64_t,uint32_t,void*,size_t);
static bool checked(int64_t n) {
    if(n>=0) return true;
    char error[2048]={0}; jolt_wgpu_last_error(error,sizeof(error));
    LOG("GPU ERROR %lld %s",(long long)n,error); return false;
}
static uint32_t u32(const unsigned char *p) { uint32_t n; memcpy(&n,p,4); return n; }
static uint64_t u64(const unsigned char *p) { uint64_t n; memcpy(&n,p,8); return n; }
static bool earth_real=false, moon_real=false;
static uint32_t surface_width=1080, surface_height=2160;
static double position=0.0, rate=1.0;
static bool playing=true, one_finger=false, two_fingers=false, moved=false, scrubbing=false;
static float down_x=0.0f, initial_x=0.0f, initial_y=0.0f;
static float finger_x[2]={0.0f,0.0f}, finger_y[2]={0.0f,0.0f};
static SDL_FingerID finger_id[2]={0,0};
static bool finger_active[2]={false,false};
static uint64_t down_at=0;
static int finger_slot(SDL_FingerID id) {
    if(finger_active[0] && finger_id[0]==id) return 0;
    if(finger_active[1] && finger_id[1]==id) return 1;
    return -1;
}
static void log_scrub_state(void) {
    LOG("APP_SCRUB position=%.2f playing=%d rate=%.2f",position,playing,rate);
}
static void handle_input(const SDL_Event *e,SDL_Window *window) {
    // Keep the touch path authoritative. SDL can synthesize mouse events for
    // touch contacts; ignore those defensively even with synthesis disabled.
    if((e->type==SDL_EVENT_MOUSE_BUTTON_DOWN || e->type==SDL_EVENT_MOUSE_BUTTON_UP) &&
       e->button.which==SDL_TOUCH_MOUSEID) return;
    if(e->type==SDL_EVENT_MOUSE_MOTION && e->motion.which==SDL_TOUCH_MOUSEID) return;
    if(e->type==SDL_EVENT_FINGER_DOWN) {
        int slot=!finger_active[0]?0:(!finger_active[1]?1:-1);
        if(slot<0) return;
        finger_id[slot]=e->tfinger.fingerID; finger_active[slot]=true;
        finger_x[slot]=e->tfinger.x; finger_y[slot]=e->tfinger.y;
        if(slot==0) {
            one_finger=true; scrubbing=true; down_x=e->tfinger.x;
            initial_x=e->tfinger.x; initial_y=e->tfinger.y;
            down_at=SDL_GetTicks(); moved=false;
        } else { two_fingers=true; moved=true; }
    } else if(e->type==SDL_EVENT_FINGER_MOTION) {
        int slot=finger_slot(e->tfinger.fingerID);
        if(slot<0) return;
        float old_y=finger_y[slot];
        finger_x[slot]=e->tfinger.x; finger_y[slot]=e->tfinger.y;
        if(two_fingers) {
            rate=fmin(4.0,fmax(0.25,rate*exp(-(e->tfinger.y-old_y)*8.0)));
        } else if(one_finger) {
            double dx=(double)e->tfinger.x-down_x;
            position=fmod(position+dx*120.0,120.0);
            if(position<0.0) position+=120.0;
            down_x=e->tfinger.x;
            int w=1,h=1; SDL_GetWindowSizeInPixels(window,&w,&h);
            if(fabs((e->tfinger.x-initial_x)*w)+fabs((e->tfinger.y-initial_y)*h)>12.0) moved=true;
        }
    } else if(e->type==SDL_EVENT_FINGER_UP || e->type==SDL_EVENT_FINGER_CANCELED) {
        int slot=finger_slot(e->tfinger.fingerID);
        bool was_scrubbing=scrubbing, was_moved=moved, was_two=two_fingers;
        if(slot>=0) finger_active[slot]=false;
        if(!finger_active[0] && !finger_active[1]) {
            if(e->type==SDL_EVENT_FINGER_UP && one_finger && !two_fingers && !moved && SDL_GetTicks()-down_at<350) {
                playing=!playing; log_scrub_state();
            }
            one_finger=false; two_fingers=false; scrubbing=false;
        } else {
            if(!finger_active[0] && finger_active[1]) {
                finger_id[0]=finger_id[1]; finger_x[0]=finger_x[1]; finger_y[0]=finger_y[1];
                finger_active[0]=true; finger_active[1]=false; down_x=finger_x[0];
            }
            two_fingers=finger_active[0] && finger_active[1];
            one_finger=finger_active[0] && !finger_active[1];
        }
        if(was_scrubbing && (was_moved || was_two)) log_scrub_state();
    } else if(e->type==SDL_EVENT_MOUSE_BUTTON_DOWN && e->button.button==SDL_BUTTON_LEFT) {
        down_x=e->button.x; initial_x=down_x; initial_y=e->button.y;
        down_at=SDL_GetTicks(); moved=false; scrubbing=true; one_finger=true; two_fingers=false;
    } else if(e->type==SDL_EVENT_MOUSE_MOTION && scrubbing && one_finger) {
        int w=1,h=1; SDL_GetWindowSizeInPixels(window,&w,&h);
        position=fmod(position+((double)e->motion.x-down_x)/fmax(1,w)*120.0,120.0);
        if(position<0.0) position+=120.0;
        if(fabs((e->motion.x-initial_x))+fabs((e->motion.y-initial_y))>12.0) moved=true;
        down_x=e->motion.x;
    } else if(e->type==SDL_EVENT_MOUSE_BUTTON_UP && e->button.button==SDL_BUTTON_LEFT && scrubbing) {
        if(!moved && SDL_GetTicks()-down_at<350) { playing=!playing; log_scrub_state(); }
        else if(moved) log_scrub_state();
        scrubbing=false; one_finger=false;
    }
}
static void put_f32(unsigned char *p,float value) { memcpy(p,&value,sizeof(value)); }
static size_t command_size(uint32_t op) {
    static const uint8_t sizes[]={0,42,2,26,18,10,18,19,14,19,18,14,18};
    return op<sizeof(sizes) ? sizes[op] : 0;
}
static void letterbox_viewports(unsigned char *data,size_t size) {
    if(size<12 || u32(data)!=1) return;
    double scale_x=(double)surface_width/1080.0, scale_y=(double)surface_height/2160.0;
    double scale=scale_x<scale_y ? scale_x : scale_y;
    float width=(float)(1080.0*scale), height=(float)(2160.0*scale);
    float x=(float)(((double)surface_width-width)*0.5), y=(float)(((double)surface_height-height)*0.5);
    size_t off=12;
    while(off<size) {
        if(size-off<2) return;
        uint32_t op=(uint32_t)data[off] | ((uint32_t)data[off+1]<<8);
        size_t record=command_size(op);
        if(record<2 || record>size-off) return;
        if(op==3) {
            put_f32(data+off+2,x); put_f32(data+off+6,y);
            put_f32(data+off+10,width); put_f32(data+off+14,height);
        }
        off+=record;
    }
}
static int64_t replay(int64_t ctx,const char *name) {
    size_t size=0; unsigned char *data=SDL_LoadFile(name,&size);
    if(!data) { LOG("asset %s: %s",name,SDL_GetError()); return -1; }
    size_t off=0; bool ok=true; int64_t status=0;
    while(off<size && ok) {
        if(size-off<20) { ok=false; break; }
        unsigned char *r=data+off; uint32_t op=u32(r),arg=u32(r+12),n=u32(r+16); uint64_t id=u64(r+4);
        off+=20; if(n>size-off) {ok=false;break;} const void *p=data+off; off+=n;
        int64_t result=-1; unsigned char *external_texture=NULL;
        if(op==8 && (id==1 || id==4)) {
            const char *asset=id==1 ? "earth_1024.rgba" : "moon_512.rgba";
            size_t expected=id==1 ? 1024u*512u*4u : 512u*256u*4u, asset_size=0;
            external_texture=SDL_LoadFile(asset,&asset_size);
            if(external_texture && asset_size==expected) {
                p=external_texture; n=(uint32_t)asset_size;
                if(id==1) earth_real=true; else moon_real=true;
            } else if(external_texture) { SDL_free(external_texture); external_texture=NULL; }
        }
        switch(op) {
        case 1: result=jolt_wgpu_create_buffer(ctx,id,arg,n); break;
        case 2: result=jolt_wgpu_write_buffer(ctx,id,0,p,n); break;
        case 3: result=jolt_wgpu_create_texture(ctx,id,p,n); break;
        case 4: result=jolt_wgpu_create_texture_view(ctx,id,arg,p,n); break;
        case 5: result=jolt_wgpu_create_sampler(ctx,id,p,n); break;
        case 6: result=jolt_wgpu_create_pipeline(ctx,id,p,n); break;
        case 7:
            letterbox_viewports((unsigned char *)p,n);
            result=jolt_wgpu_submit_frame(ctx,p,n); break;
        case 8: result=jolt_wgpu_write_texture(ctx,id,0,p,n); break;
        }
        SDL_free(external_texture);
        status=result;
        bool transient_surface=false;
        if(result==-8) {
            char error[2048]={0}; jolt_wgpu_last_error(error,sizeof(error));
            transient_surface=strstr(error,"Surface::configure") &&
                (strstr(error,"Invalid surface") || strstr(error,"queue family"));
        }
        if(result==-9 || result==-10 || result==-12 || result==-13 || transient_surface) {
            // Expected transient lifecycle races: retire and reacquire the
            // surface on the next loop without reporting a GPU operation error.
            ok=false;
        } else ok=checked(result);
    }
    SDL_free(data); return ok ? 0 : (status<0 ? status : -7);
}
static bool presented(int64_t ctx) {
    unsigned char facts[65536]; int64_t n=jolt_wgpu_poll(ctx,1,facts,sizeof(facts));
    if(!checked(n) || n>(int64_t)sizeof(facts)) return false;
    size_t off=0; bool found=false;
    while(off<(size_t)n) {
        if((size_t)n-off<14) return false;
        unsigned kind=facts[off]|(facts[off+1]<<8);
        if(kind==1) { found=true; off+=14; }
        else if(kind==2) {
            if((size_t)n-off<27) return false;
            LOG("SURFACE reconfigured epoch=%u extent=%ux%u format=%u",
                u32(facts+off+14),u32(facts+off+18),u32(facts+off+22),facts[off+26]);
            off+=27;
        } else { LOG("GPU asynchronous failure event=%u",kind); return false; }
    }
    return found;
}
static bool capabilities(int64_t ctx) {
    unsigned char caps[37];
    if(!checked(jolt_wgpu_query_capabilities(ctx,caps,sizeof(caps)))) return false;
    uint32_t uniform=u32(caps+17), storage=u32(caps+21), limit=u32(caps+29);
    LOG("CAPS uniform-align=%u storage-align=%u storage-limit=%u",uniform,storage,limit);
    return uniform>0 && storage>0 && 256%uniform==0 && 256%storage==0 && limit>=256;
}
static void initial_window_size(int *width,int *height) {
    const SDL_DisplayMode *mode=SDL_GetCurrentDisplayMode(SDL_GetPrimaryDisplay());
    *width=(mode && mode->w>0) ? mode->w : 1;
    *height=(mode && mode->h>0) ? mode->h : 1;
}
static bool attach(int64_t ctx,SDL_Window *window) {
    void *native=SDL_GetPointerProperty(SDL_GetWindowProperties(window),SDL_PROP_WINDOW_ANDROID_WINDOW_POINTER,NULL);
    int width=0,height=0;
    if(!SDL_GetWindowSizeInPixels(window,&width,&height) || width<=0 || height<=0) {
        LOG("SURFACE extent unavailable: %s",SDL_GetError()); return false;
    }
    // SURF_WINDOW descriptor (docs/design/dao.postgraphics.wgpu.md §5.4):
    // u32 version=1, u32 platform=3 (Android ANativeWindow*), u64 object, u64 display=0, u64 reserved=0.
    uint64_t handle[4]={((uint64_t)3<<32)|1,(uintptr_t)native,0,0};
    // The recorded scene keeps its 1080x2160 projection; recorded viewports
    // are centered and letterboxed to the current native pixel extent.
    int64_t rc=jolt_wgpu_attach_surface(ctx,1,(uint32_t)width,(uint32_t)height,handle,sizeof(handle));
    if(rc<0) {
        char error[2048]={0}; jolt_wgpu_last_error(error,sizeof(error));
        bool stale_surface=rc==-8 && strstr(error,"Surface::configure") &&
            strstr(error,"Invalid surface");
        if(stale_surface) {
            LOG("SURFACE attach retry code=%lld %s",(long long)rc,error);
            return false;
        }
        LOG("GPU ERROR %lld %s",(long long)rc,error);
        LOG("SURFACE attach native=%p result=FAIL code=%lld %s",native,(long long)rc,error);
        return false;
    }
    surface_width=(uint32_t)width; surface_height=(uint32_t)height;
    LOG("SURFACE attach native=%p extent=%dx%d viewport-fit=letterbox result=OK",native,width,height); return true;
}
int main(int argc,char **argv) {
    (void)argc; (void)argv;
    SDL_SetHint(SDL_HINT_TOUCH_MOUSE_EVENTS,"0");
    SDL_SetHint(SDL_HINT_ANDROID_BLOCK_ON_PAUSE,"0");
    SDL_SetHint(SDL_HINT_ANDROID_TRAP_BACK_BUTTON,"0");
    SDL_SetHint(SDL_HINT_ORIENTATIONS,"Portrait");
    if(!SDL_Init(SDL_INIT_VIDEO)) { LOG("SDL_Init FAIL %s",SDL_GetError()); return 1; }
#ifdef APP_SMOKE
    int window_width=0,window_height=0; initial_window_size(&window_width,&window_height);
    SDL_Window *window=SDL_CreateWindow("DatomWorld",window_width,window_height,0);
    SDL_Renderer *renderer=SDL_CreateRenderer(window,NULL);
    if(!renderer) {LOG("SDL renderer FAIL %s",SDL_GetError()); SDL_Quit();return 1;}
    LOG("SDL_VIDEO PASS driver=%s",SDL_GetCurrentVideoDriver());
    bool running=true;
    while(running) {
        SDL_Event e; while(SDL_PollEvent(&e)) if(e.type==SDL_EVENT_QUIT) running=false;
        SDL_SetRenderDrawColor(renderer,7,16,39,255); SDL_RenderClear(renderer);
        SDL_FRect rect={180,150,440,300}; SDL_SetRenderDrawColor(renderer,30,125,210,255);
        SDL_RenderFillRect(renderer,&rect); SDL_RenderPresent(renderer); SDL_Delay(16);
    }
    SDL_DestroyRenderer(renderer);
#else
    int window_width=0,window_height=0; initial_window_size(&window_width,&window_height);
    SDL_Window *window=SDL_CreateWindow("DatomWorld",window_width,window_height,SDL_WINDOW_VULKAN);
    if(!window) {LOG("SDL window FAIL %s",SDL_GetError());SDL_Quit();return 1;}
    LOG("SDL_VIDEO PASS driver=%s",SDL_GetCurrentVideoDriver());
    if(jolt_wgpu_layout_version()!=1) {SDL_Quit();return 1;}
    uint64_t config[3]={1,0,0}; int64_t ctx=jolt_wgpu_create_context(config,sizeof(config));
    bool ok=checked(ctx) && capabilities(ctx) && attach(ctx,window) && replay(ctx,"init.bin")==0;
    if(ok) LOG("APP_TEXTURES earth=%s moon=%s",earth_real?"real":"procedural",moon_real?"real":"procedural");
    bool running=ok, attached=ok, active=true;
    uint64_t last_tick=SDL_GetTicks(); int last=-1; unsigned count=0;
    while(running) {
        SDL_Event e;
        while(SDL_PollEvent(&e)) {
            handle_input(&e,window);
            if(e.type==SDL_EVENT_QUIT || e.type==SDL_EVENT_TERMINATING) running=false;
            if(e.type==SDL_EVENT_WILL_ENTER_BACKGROUND || e.type==SDL_EVENT_WINDOW_FOCUS_LOST) {
                if(attached) checked(jolt_wgpu_detach_surface(ctx));
                attached=false; active=false; LOG("LIFECYCLE background detached");
            }
            if(e.type==SDL_EVENT_DID_ENTER_FOREGROUND || e.type==SDL_EVENT_WINDOW_FOCUS_GAINED) {
                active=true; last=-1; LOG("LIFECYCLE foreground");
            }
        }
        if(!running) break;
        if(!active) {SDL_Delay(25);continue;}
        if(!attached) {attached=attach(ctx,window); if(!attached) {SDL_Delay(100);continue;}}
        uint64_t now=SDL_GetTicks();
        uint64_t elapsed=now-last_tick; last_tick=now;
        if(playing && !scrubbing) position=fmod(position+(double)elapsed*15.0*rate/1000.0,120.0);
        int frame=(int)position;
        if(frame>119) frame=119;
        if(frame!=last) {
            char name[40]; snprintf(name,sizeof(name),"frame%03d.bin",frame);
            int64_t result=replay(ctx,name);
            char diagnostic[2048]={0};
            if(result<0) jolt_wgpu_last_error(diagnostic,sizeof(diagnostic));
            bool stale_android_surface=result==-8 && strstr(diagnostic,"Surface::configure") &&
                (strstr(diagnostic,"queue family") || strstr(diagnostic,"Invalid surface"));
            // TODO: matching wgpu diagnostic text is fragile; safe error fallthrough remains.
            if(result==-9 || result==-10 || result==-12 || result==-13 || stale_android_surface) {
                // Android may destroy the surface just before SDL delivers
                // WILL_ENTER_BACKGROUND. Retire it and let the next event step
                // decide whether to sleep or attach the current native window.
                checked(jolt_wgpu_detach_surface(ctx)); attached=false; last=-1;
                LOG("SURFACE retry code=%lld",(long long)result);
                SDL_Delay(25); continue;
            }
            if(result<0) {running=false;ok=false;break;}
            if(!presented(ctx)) {running=false;ok=false;break;}
            last=frame; ++count;
            LOG("APP_FRAME PASS presented=%u sample=%d tick=%llu",count,frame,(unsigned long long)SDL_GetTicks());
        }
        SDL_Delay(5);
    }
    if(ctx>0) checked(jolt_wgpu_destroy_context(ctx));
    LOG("APP_EXIT %s frames=%u",ok?"PASS":"FAIL",count);
#endif
    SDL_DestroyWindow(window); SDL_Quit(); return 0;
}
