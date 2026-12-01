#define SDL_MAIN_USE_CALLBACKS 1
#include <SDL3/SDL.h>
#include <SDL3/SDL_main.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <math.h>
#include <limits.h>
#include <objc/message.h>
#include <objc/runtime.h>
#define LOG(...) do { fprintf(stdout,__VA_ARGS__); fputc('\n',stdout); fflush(stdout); } while(0)
extern int ios_chez_start(const char*);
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
static bool earth_real=false,moon_real=false; static uint32_t surface_width=1,surface_height=1; static char asset_root[PATH_MAX];
static SDL_Window *window; static int64_t ctx=-1; static unsigned count=0; static int sample=0; static uint64_t last_tick=0; static uint64_t app_started_at=0;
static void asset_path(char*out,size_t n,const char*name){snprintf(out,n,"%s%s",asset_root,name);}
static void procedural_rgba(unsigned char*out,uint32_t w,uint32_t h,int kind){for(uint32_t y=0;y<h;y++)for(uint32_t x=0;x<w;x++){unsigned i=(y*w+x)*4;int noise=(int)((x*37+y*73+x*y*11)%31);if(kind==0){int land=(int)(102+10*sin(y*0.58)+8*cos(x*0.43+y*0.17)+noise)>127;if(land){out[i]=30;out[i+1]=(unsigned char)(105+noise);out[i+2]=55;}else{out[i]=18;out[i+1]=(unsigned char)(65+noise);out[i+2]=(unsigned char)(185+noise);}}else{int c=105+noise+(((x*13+y*7)%43)<7?-45:15);out[i]=out[i+1]=out[i+2]=(unsigned char)c;}out[i+3]=255;}}
static uint32_t u32(const unsigned char*p){uint32_t n;memcpy(&n,p,4);return n;} static uint64_t u64(const unsigned char*p){uint64_t n;memcpy(&n,p,8);return n;}
static bool checked(int64_t n){if(n>=0)return true;char e[2048]={0};jolt_wgpu_last_error(e,sizeof(e));LOG("GPU ERROR %lld %s",(long long)n,e);return false;}
static size_t command_size(uint32_t op){static const uint8_t z[]={0,42,2,26,18,10,18,19,14,19,18,14,18};return op<sizeof(z)?z[op]:0;}
static void letterbox(unsigned char*d,size_t n){if(n<12||u32(d)!=1)return;float sx=(float)surface_width/1080.f,sy=(float)surface_height/2160.f,s=sx<sy?sx:sy,w=1080*s,h=2160*s,x=(surface_width-w)*.5f,y=(surface_height-h)*.5f;size_t o=12;while(o<n){if(n-o<2)return;uint32_t op=d[o]|((uint32_t)d[o+1]<<8);size_t z=command_size(op);if(z<2||z>n-o)return;if(op==3){memcpy(d+o+2,&x,4);memcpy(d+o+6,&y,4);memcpy(d+o+10,&w,4);memcpy(d+o+14,&h,4);}o+=z;}}
static int64_t replay(const char*name){char path[PATH_MAX];asset_path(path,sizeof(path),name);size_t n=0;unsigned char*d=SDL_LoadFile(path,&n);if(!d){LOG("ASSET missing %s %s",path,SDL_GetError());return -1;}size_t o=0;bool ok=true;int64_t rc=0;while(o<n&&ok){if(n-o<20){ok=false;break;}unsigned char*r=d+o;uint32_t op=u32(r),arg=u32(r+12),len=u32(r+16);uint64_t id=u64(r+4);o+=20;if(len>n-o){ok=false;break;}const void*p=d+o;o+=len;unsigned char*t=NULL;if(op==8&&(id==1||id==4)){const char*f=id==1?"earth_1024.rgba":"moon_512.rgba";size_t ex=id==1?1024u*512u*4u:512u*256u*4u,got=0;char texpath[PATH_MAX];asset_path(texpath,sizeof(texpath),f);t=SDL_LoadFile(texpath,&got);if(t&&got==ex){p=t;len=(uint32_t)got;if(id==1)earth_real=true;else moon_real=true;}else{SDL_free(t);t=NULL;}}switch(op){case 1:rc=jolt_wgpu_create_buffer(ctx,id,arg,len);break;case 2:rc=jolt_wgpu_write_buffer(ctx,id,0,p,len);break;case 3:rc=jolt_wgpu_create_texture(ctx,id,p,len);break;case 4:rc=jolt_wgpu_create_texture_view(ctx,id,arg,p,len);break;case 5:rc=jolt_wgpu_create_sampler(ctx,id,p,len);break;case 6:rc=jolt_wgpu_create_pipeline(ctx,id,p,len);break;case 7:letterbox((unsigned char*)p,len);rc=jolt_wgpu_submit_frame(ctx,p,len);break;case 8:rc=jolt_wgpu_write_texture(ctx,id,0,p,len);break;default:rc=-7;}SDL_free(t);ok=checked(rc);}SDL_free(d);return ok?0:(rc<0?rc:-7);}
static bool presented(void){unsigned char b[65536];int64_t n=jolt_wgpu_poll(ctx,1,b,sizeof(b));if(!checked(n)||n>(int64_t)sizeof(b))return false;size_t o=0;bool yes=false;while(o<(size_t)n){if((size_t)n-o<14)return false;unsigned k=b[o]|(b[o+1]<<8);if(k==1){yes=true;o+=14;}else if(k==2)o+=27;else return false;}return yes;}
static bool attach(void){void*uw=SDL_GetPointerProperty(SDL_GetWindowProperties(window),SDL_PROP_WINDOW_UIKIT_WINDOW_POINTER,NULL);if(!uw)return false;id vc=((id(*)(id,SEL))objc_msgSend)((id)uw,sel_registerName("rootViewController"));id v=((id(*)(id,SEL))objc_msgSend)(vc,sel_registerName("view"));int x=0,y=0;if(!v||!SDL_GetWindowSizeInPixels(window,&x,&y)||x<1||y<1)return false;uint64_t d[4]={((uint64_t)2<<32)|1,(uintptr_t)v,0,0};if(!checked(jolt_wgpu_attach_surface(ctx,1,x,y,d,sizeof(d))))return false;surface_width=x;surface_height=y;LOG("SURFACE UIKit extent=%dx%d portrait",x,y);return true;}
static long frame_budget=120;
SDL_AppResult SDL_AppInit(void **state,int argc,char **argv){(void)state;for(int i=1;i<argc;i++){if(!strcmp(argv[i],"--frames")&&i+1<argc){frame_budget=atol(argv[++i]);}}const char*base=SDL_GetBasePath();if(base)snprintf(asset_root,sizeof(asset_root),"%s",base);SDL_SetHint(SDL_HINT_ORIENTATIONS,"Portrait");if(!SDL_Init(SDL_INIT_VIDEO)){LOG("SDL INIT FAIL %s",SDL_GetError());return SDL_APP_FAILURE;}const SDL_DisplayMode*m=SDL_GetCurrentDisplayMode(SDL_GetPrimaryDisplay());window=SDL_CreateWindow("DatomWorld",m&&m->w>0?m->w:1,m&&m->h>0?m->h:1,0);if(!window){LOG("SDL WINDOW FAIL %s",SDL_GetError());return SDL_APP_FAILURE;}LOG("SDL_VIDEO PASS driver=%s",SDL_GetCurrentVideoDriver());if(jolt_wgpu_layout_version()!=1)return SDL_APP_FAILURE;uint64_t cfg[3]={1,0,0};ctx=jolt_wgpu_create_context(cfg,sizeof(cfg));unsigned char caps[37];if(!checked(ctx)||!checked(jolt_wgpu_query_capabilities(ctx,caps,sizeof(caps)))||!attach())return SDL_APP_FAILURE;if(replay("init.bin")<0)return SDL_APP_FAILURE;LOG("APP_TEXTURES earth=%s moon=%s",earth_real?"real":"procedural",moon_real?"real":"procedural");last_tick=SDL_GetTicks();app_started_at=last_tick;return SDL_APP_CONTINUE;}
SDL_AppResult SDL_AppEvent(void *state,SDL_Event*e){(void)state;if(e->type==SDL_EVENT_QUIT||e->type==SDL_EVENT_TERMINATING)return SDL_APP_SUCCESS;if(e->type==SDL_EVENT_WILL_ENTER_BACKGROUND){if(ctx>0)jolt_wgpu_detach_surface(ctx);return SDL_APP_CONTINUE;}if(e->type==SDL_EVENT_DID_ENTER_FOREGROUND){if(ctx>0&&!attach())return SDL_APP_FAILURE;}return SDL_APP_CONTINUE;}
SDL_AppResult SDL_AppIterate(void *state){(void)state;if(frame_budget>0&&count>=frame_budget)return SDL_APP_SUCCESS;uint64_t now=SDL_GetTicks();if(count==0 && now-app_started_at<2000)return SDL_APP_CONTINUE;if(now-last_tick<66)return SDL_APP_CONTINUE;last_tick=now;char name[40];snprintf(name,sizeof(name),"frame%03d.bin",sample++%120);if(replay(name)<0||!presented())return SDL_APP_FAILURE;++count;LOG("APP_FRAME PASS presented=%u sample=%d",count,sample-1);return (frame_budget>0&&count>=frame_budget)?SDL_APP_SUCCESS:SDL_APP_CONTINUE;}
void SDL_AppQuit(void*state,SDL_AppResult result){(void)state;(void)result;if(ctx>0){jolt_wgpu_detach_surface(ctx);checked(jolt_wgpu_destroy_context(ctx));ctx=-1;}if(window){SDL_DestroyWindow(window);window=NULL;}SDL_Quit();LOG("APP_EXIT frames=%u",count);}
