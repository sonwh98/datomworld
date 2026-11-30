//! W0a native ABI. Caller owns all pointer lifetimes for the duration of a call.
//! Calls are serialized by the host's single-step owner; registries are process scoped.
#![allow(clippy::missing_safety_doc)]
use std::{
    collections::{HashMap, HashSet},
    panic::{catch_unwind, AssertUnwindSafe},
    sync::{Arc, Mutex, MutexGuard, OnceLock},
};
mod context;
mod events;
mod replay;
mod surface;
use context::*;
type Result<T> = std::result::Result<T, (i64, String)>;
fn fail<T>(code: i64, msg: impl Into<String>) -> Result<T> {
    Err((code, msg.into()))
}
fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}
static ERROR: Mutex<String> = Mutex::new(String::new());
static STATE: OnceLock<Mutex<State>> = OnceLock::new();
#[derive(Default)]
struct State {
    next: i64,
    device_epoch: u32,
    contexts: HashMap<i64, Context>,
}
impl State {
    fn next_handles(&self) -> Result<(i64, u32)> {
        let id = self
            .next
            .checked_add(1)
            .ok_or_else(|| (-5, "context IDs exhausted".into()))?;
        let epoch = self
            .device_epoch
            .checked_add(1)
            .ok_or_else(|| (-5, "device epochs exhausted".into()))?;
        Ok((id, epoch))
    }
}
fn state() -> MutexGuard<'static, State> {
    lock(STATE.get_or_init(|| Mutex::new(State::default())))
}
fn boundary(f: impl FnOnce() -> Result<i64>) -> i64 {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(Ok(v)) => v,
        Ok(Err((code, msg))) => {
            *lock(&ERROR) = msg;
            code
        }
        Err(p) => {
            *lock(&ERROR) = p
                .downcast_ref::<&str>()
                .map(|s| s.to_string())
                .or_else(|| p.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "Rust panic".into());
            -99
        }
    }
}
fn with_ctx(id: i64, f: impl FnOnce(&mut Context) -> Result<i64>) -> Result<i64> {
    let mut s = state();
    f(s.contexts
        .get_mut(&id)
        .ok_or_else(|| (-1, "invalid context".into()))?)
}
unsafe fn bytes<'a>(ptr: *const u8, len: usize) -> Result<&'a [u8]> {
    if len == 0 {
        return Ok(&[]);
    }
    if ptr.is_null() || len > isize::MAX as usize {
        return fail(-1, "invalid input pointer/length");
    }
    Ok(unsafe { std::slice::from_raw_parts(ptr, len) })
}
unsafe fn output(ptr: *mut u8, cap: usize, data: &[u8]) -> Result<i64> {
    if cap >= data.len() && !data.is_empty() {
        if ptr.is_null() {
            return fail(-1, "null output");
        }
        unsafe { std::ptr::copy_nonoverlapping(data.as_ptr(), ptr, data.len()) };
    }
    Ok(data.len() as i64)
}
fn u16at(b: &[u8], n: usize) -> u16 {
    u16::from_le_bytes(b[n..n + 2].try_into().unwrap())
}
fn u32at(b: &[u8], n: usize) -> u32 {
    u32::from_le_bytes(b[n..n + 4].try_into().unwrap())
}
fn u64at(b: &[u8], n: usize) -> u64 {
    u64::from_le_bytes(b[n..n + 8].try_into().unwrap())
}
fn f32at(b: &[u8], n: usize) -> f32 {
    f32::from_bits(u32at(b, n))
}
fn descriptor(b: &[u8], len: usize) -> Result<()> {
    if b.len() != len || u32at(b, 0) != 1 {
        return fail(-7, "invalid descriptor size/version");
    }
    Ok(())
}
fn valid_id(id: u64) -> bool {
    id > 0 && id <= (1u64 << 53) - 1
}
macro_rules! abi {
    ($name:ident($($arg:ident:$ty:ty),*) $body:block) => {
        #[unsafe(no_mangle)]
        pub unsafe extern "C" fn $name($($arg:$ty),*) -> i64 { boundary(|| $body) }
    };
}
#[unsafe(no_mangle)]
pub extern "C" fn jolt_wgpu_layout_version() -> u32 {
    boundary(|| Ok(1)) as u32
}
abi!(jolt_wgpu_last_error(buf:*mut u8,cap:usize) {
    let e = lock(&ERROR);
    if cap > 0 { if buf.is_null() { return Ok(-1); } // Preserve the diagnostic being queried.
        let n = e.len().min(cap-1);
        unsafe { std::ptr::copy_nonoverlapping(e.as_ptr(),buf,n); *buf.add(n)=0; }
    } Ok(e.len() as i64)
});
abi!(jolt_wgpu_create_context(cfg:*const u8,cfg_len:usize) {
    let b = unsafe { bytes(cfg,cfg_len)? }; descriptor(b,24)?;
    #[cfg(feature="test-panic")]
    if u32at(b,4)==0x50414e49 { panic!("injected ABI panic"); }
    if u32at(b,4)!=0 || u64at(b,16)!=0 { return fail(-7,"nonzero context reserved fields"); }
    let mut s=state();
    let (next,epoch)=s.next_handles()?;
    let ctx=Context::new(u64at(b,8), epoch)?;
    s.next=next; s.device_epoch=epoch; s.contexts.insert(next,ctx); Ok(next)
});
abi!(jolt_wgpu_destroy_context(ctx:i64) { with_ctx(ctx,|c| {c.ensure_window_thread()?;Ok(0)})?; if state().contexts.remove(&ctx).is_none() { return fail(-1,"invalid context"); } Ok(0) });
abi!(jolt_wgpu_attach_surface(ctx:i64,kind:u32,width:u32,height:u32,handle:*const u8,handle_len:usize) {
    let b=unsafe { bytes(handle,handle_len)? };
    with_ctx(ctx,|c| c.attach(kind,width,height,b))
});
abi!(jolt_wgpu_detach_surface(ctx:i64) { with_ctx(ctx,|c| c.detach()) });
abi!(jolt_wgpu_resize(ctx:i64,width:u32,height:u32) { with_ctx(ctx,|c| { if !c.attached() { return fail(-11,"no surface attached"); } c.resize(width,height) }) });
abi!(jolt_wgpu_query_capabilities(ctx:i64,buf:*mut u8,cap:usize) { with_ctx(ctx,|c| unsafe { output(buf,cap,&c.caps()) }) });
abi!(jolt_wgpu_create_buffer(ctx:i64,res_id:u64,usage:u32,size:u64) {
    with_ctx(ctx,|c| {
        c.admit(res_id)?;
        if usage==0 || usage & !31 !=0 || size==0 || size>c.device.limits().max_buffer_size { return fail(-1,"invalid buffer usage/size"); }
        let mut u=wgpu::BufferUsages::empty();
        for (bit,v) in [(1,wgpu::BufferUsages::COPY_DST),(2,wgpu::BufferUsages::VERTEX),(4,wgpu::BufferUsages::INDEX),(8,wgpu::BufferUsages::UNIFORM),(16,wgpu::BufferUsages::STORAGE)] { if usage&bit!=0 {u|=v;} }
        let scope=c.device.push_error_scope(wgpu::ErrorFilter::Validation);
        let b=c.device.create_buffer(&wgpu::BufferDescriptor {label:None,size,usage:u,mapped_at_creation:false});
        Context::check(scope,-8)?; c.resources.insert(res_id,Resource::Buffer(b)); Ok(0)
    })
});
abi!(jolt_wgpu_create_texture(ctx:i64,res_id:u64,desc:*const u8,desc_len:usize) {
    let b=unsafe {bytes(desc,desc_len)?}; descriptor(b,24)?;
    with_ctx(ctx,|c| {
        c.admit(res_id)?;
        let (w,h,mips)=(u32at(b,4),u32at(b,8),u32at(b,16));
        let format=format(u16at(b,12))?; let bits=u16at(b,14);
        if w==0 || h==0 || mips==0 || bits & !15!=0 || u32at(b,20)!=1 {return fail(-7,"invalid texture descriptor");}
        let mut usage=wgpu::TextureUsages::COPY_DST;
        for (bit,v) in [(1,wgpu::TextureUsages::COPY_SRC),(2,wgpu::TextureUsages::RENDER_ATTACHMENT),(4,wgpu::TextureUsages::TEXTURE_BINDING),(8,wgpu::TextureUsages::STORAGE_BINDING)] {if bits&bit!=0 {usage|=v;}}
        let scope=c.device.push_error_scope(wgpu::ErrorFilter::Validation);
        let t=c.device.create_texture(&wgpu::TextureDescriptor {label:None,size:wgpu::Extent3d{width:w,height:h,depth_or_array_layers:1},mip_level_count:mips,sample_count:1,dimension:wgpu::TextureDimension::D2,format,usage,view_formats:&[]});
        Context::check(scope,-8)?; c.resources.insert(res_id,Resource::Texture(t)); Ok(0)
    })
});
abi!(jolt_wgpu_create_texture_view(ctx:i64,view_id:u64,texture_id:u64,desc:*const u8,desc_len:usize) {
    let b=unsafe {bytes(desc,desc_len)?}; descriptor(b,16)?;
    with_ctx(ctx,|c| { c.admit(view_id)?; let t=c.texture(texture_id)?;
        if u16at(b,14)!=0 || u16at(b,12)>1 || u32at(b,8)==0 {return fail(-7,"invalid view descriptor");}
        if u32at(b,4).checked_add(u32at(b,8)).is_none_or(|end|end>t.mip_level_count()) {return fail(-7,"view mip range outside texture");}
        let scope=c.device.push_error_scope(wgpu::ErrorFilter::Validation);
        let base_mip = u32at(b, 4);
        let mip_count = u32at(b, 8);
        let aspect = u16at(b, 12);
        let format = t.format();
        let v=t.create_view(&wgpu::TextureViewDescriptor {base_mip_level:base_mip,mip_level_count:Some(mip_count),aspect:if aspect==1 {wgpu::TextureAspect::DepthOnly} else {wgpu::TextureAspect::All},..Default::default()});
        let extent=(t.width().checked_shr(base_mip).unwrap_or(0).max(1),t.height().checked_shr(base_mip).unwrap_or(0).max(1));
        Context::check(scope,-8)?; c.resources.insert(view_id,Resource::View{view:v,parent:texture_id,extent,base_mip,mip_count,aspect,format}); Ok(0)
    })
});
abi!(jolt_wgpu_create_sampler(ctx:i64,res_id:u64,desc:*const u8,desc_len:usize) {
    let b=unsafe {bytes(desc,desc_len)?}; descriptor(b,14)?;
    if (4..10).step_by(2).any(|n|u16at(b,n)>1) || u16at(b,10)>2 || u16at(b,12)!=0 {return fail(-7,"invalid sampler descriptor");}
    with_ctx(ctx,|c| { c.admit(res_id)?;
        let filter=|n|if u16at(b,n)==0 {wgpu::FilterMode::Nearest}else{wgpu::FilterMode::Linear};
        let address=match u16at(b,10) {0=>wgpu::AddressMode::ClampToEdge,1=>wgpu::AddressMode::Repeat,_=>wgpu::AddressMode::MirrorRepeat};
        let s=c.device.create_sampler(&wgpu::SamplerDescriptor {mag_filter:filter(4),min_filter:filter(6),mipmap_filter:if u16at(b,8)==0 {wgpu::MipmapFilterMode::Nearest}else{wgpu::MipmapFilterMode::Linear},address_mode_u:address,address_mode_v:address,address_mode_w:address,..Default::default()});
        c.resources.insert(res_id,Resource::Sampler(s)); Ok(0)
    })
});
abi!(jolt_wgpu_create_pipeline(ctx:i64,res_id:u64,cfg:*const u8,cfg_len:usize) {
    let b=unsafe {bytes(cfg,cfg_len)?};
    if b.len()<16 {return fail(-7,"short pipeline config");} descriptor(&b[..16],16)?;
    if u32at(b,4)>6 || !matches!(b[8],0..=5|255) || b[9]>1 || b[10]>3 || b[11]>1 || b[12..16]!=[0;4] || (b[9]==0 && b[10]!=0) {return fail(-7,"invalid pipeline config");}
    let wgsl=std::str::from_utf8(&b[16..]).map_err(|e|(-6,e.to_string()))?;
    if wgsl.is_empty() && !matches!(u32at(b,4),2|3) {return fail(-6,"pipeline cfg must be followed by UTF-8 WGSL (W0a convention)");}
    with_ctx(ctx,|c|c.pipeline(res_id,b,wgsl))
});
abi!(jolt_wgpu_write_buffer(ctx:i64,res_id:u64,offset:u64,data:*const u8,len:usize) {
    let b=unsafe {bytes(data,len)?}; with_ctx(ctx,|c| {
        let buffer=c.buffer(res_id)?;
        if offset%4!=0 || len%4!=0 || offset.checked_add(len as u64).is_none_or(|end|end>buffer.size()) || !buffer.usage().contains(wgpu::BufferUsages::COPY_DST) {c.poisoned.insert(res_id);return fail(-7,"invalid buffer upload range/usage");}
        let scope=c.device.push_error_scope(wgpu::ErrorFilter::Validation); c.queue.write_buffer(buffer,offset,b);
        if let Err(e)=Context::check(scope,-8) {c.poisoned.insert(res_id);return Err(e);} Ok(0)
    })
});
abi!(jolt_wgpu_write_texture(ctx:i64,res_id:u64,mip:u32,data:*const u8,len:usize) {
    let b=unsafe {bytes(data,len)?}; with_ctx(ctx,|c| {
        let t=c.texture(res_id)?;
        if mip>=t.mip_level_count() {c.poisoned.insert(res_id);return fail(-7,"invalid mip");}
        let (w,h)=((t.width()>>mip).max(1),(t.height()>>mip).max(1));
        let pixel=match t.format() {wgpu::TextureFormat::Rgba8Unorm|wgpu::TextureFormat::Bgra8Unorm=>4,wgpu::TextureFormat::Rgba16Float=>8,wgpu::TextureFormat::Rgba32Float=>16,_=>{c.poisoned.insert(res_id);return fail(-8,"depth upload unsupported");}};
        if (w as u64)*(h as u64)*pixel as u64!=len as u64 {c.poisoned.insert(res_id);return fail(-7,"texture upload length mismatch");}
        let scope=c.device.push_error_scope(wgpu::ErrorFilter::Validation);
        c.queue.write_texture(wgpu::TexelCopyTextureInfo {texture:t,mip_level:mip,origin:wgpu::Origin3d::ZERO,aspect:wgpu::TextureAspect::All},b,wgpu::TexelCopyBufferLayout {offset:0,bytes_per_row:Some(w*pixel),rows_per_image:Some(h)},wgpu::Extent3d{width:w,height:h,depth_or_array_layers:1});
        if let Err(e)=Context::check(scope,-8) {c.poisoned.insert(res_id);return Err(e);} Ok(0)
    })
});
abi!(jolt_wgpu_destroy_resource(ctx:i64,res_id:u64) {with_ctx(ctx,|c| {if c.resources.remove(&res_id).is_none(){return fail(-2,"unknown resource");} Ok(0)})});
abi!(jolt_wgpu_submit_frame(ctx:i64,cmd:*const u8,cmd_len:usize) {
    let b=unsafe {bytes(cmd,cmd_len)?}; let frame=replay::decode(b)?;
    with_ctx(ctx,|c|replay::submit(c,&frame))
});
abi!(jolt_wgpu_poll(ctx:i64,wait:u32,buf:*mut u8,cap:usize) {
    if wait>1 {return fail(-1,"invalid wait flag");}
    with_ctx(ctx,|c| {
        c.device.poll(if wait==1 {wgpu::PollType::Wait {submission_index:None,timeout:Some(std::time::Duration::from_secs(30))}} else {wgpu::PollType::Poll}).map_err(|e|(-5,e.to_string()))?;
        // Test-only hook used by the iOS Simulator harness to hold the real
        // collect-safe poll entry open after its Metal wait has returned.
        #[cfg(feature="simulator-gates")]
        unsafe { chez_test_poll_hold(); }
        let mut facts=lock(&c.async_facts);
        let mut snapshot=c.events.clone();snapshot.extend(&facts.ordinary);
        if let Some(lost)=&facts.device_lost {snapshot.extend(lost);}
        let n=snapshot.len(); let result=unsafe {output(buf,cap,&snapshot)?};
        if cap>=n {c.events.clear();facts.ordinary.clear();facts.device_lost=None;} Ok(result)
    })
});
#[cfg(feature="simulator-gates")]
unsafe extern "C" { fn chez_test_poll_hold(); }
#[cfg(any(test, feature = "test-readback"))]
abi!(jolt_wgpu_test_readback(ctx:i64,res_id:u64,mip:u32,x:u32,y:u32,w:u32,h:u32,buf:*mut u8,cap:usize) {
    with_ctx(ctx,|c|c.readback(res_id,mip,x,y,w,h,buf,cap))
});
#[cfg(test)]
pub fn test_submission_count(ctx: i64) -> u64 {
    state().contexts[&ctx].submissions
}

#[cfg(test)]
mod state_tests {
    use super::*;
    #[test]
    fn independent_device_epoch_exhaustion() {
        let mut s = State::default();
        s.next = 100;
        s.device_epoch = 7;
        assert_eq!(s.next_handles().unwrap(), (101, 8));
        s.device_epoch = u32::MAX;
        assert_eq!(s.next_handles().unwrap_err().0, -5);
        assert_eq!(s.contexts.len(), 0);
        assert_eq!(s.next, 100);
        println!(
            "{}",
            r#"W0A_CHECK {"check":"independent_epoch_and_exhaustion","status":"pass","cases":2}"#
        );
    }
}
#[cfg(test)]
pub fn test_reject_corpus(ctx: i64) -> usize {
    let before = test_submission_count(ctx);
    let mut rejected = 0;
    for (name, expected, payload) in replay::fixture_records() {
        if expected == -7 {
            assert_eq!(
                unsafe { jolt_wgpu_submit_frame(ctx, payload.as_ptr(), payload.len()) },
                -7,
                "{name}"
            );
            assert_eq!(
                test_submission_count(ctx),
                before,
                "submission after {name}"
            );
            rejected += 1;
        }
    }
    rejected
}
