// Layout-2 and earlier entry points for the isolated predecessor targets.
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
fn valid_id(id: u64) -> bool {
    id > 0 && id <= (1u64 << 53) - 1
}
macro_rules! abi {
    ($name:ident($($arg:ident:$ty:ty),*) $body:block) => {
        #[cfg_attr(feature = "legacy-abi", unsafe(no_mangle))]
        pub unsafe extern "C" fn $name($($arg:$ty),*) -> i64 { boundary(|| $body) }
    };
}
pub(crate) const EXT_WRITE_TEXTURE_REGION: u64 = 1 << 0;
pub(crate) const EXT_GPU_COMPLETION_EVENTS: u64 = 1 << 1;
pub(crate) const EXT_DEVICE_EPOCH_QUERY: u64 = 1 << 2;
pub(crate) const EXT_IRREVOCABLE_SUBMIT_ACCEPTANCE: u64 = 1 << 3;
pub(crate) const SUPPORTED_EXTENSIONS: u64 = EXT_WRITE_TEXTURE_REGION
    | EXT_GPU_COMPLETION_EVENTS
    | EXT_DEVICE_EPOCH_QUERY
    | EXT_IRREVOCABLE_SUBMIT_ACCEPTANCE;

#[cfg_attr(feature = "legacy-abi", unsafe(no_mangle))]
pub extern "C" fn jolt_wgpu_layout_version() -> u32 {
    if cfg!(feature = "layout-2") {
        2
    } else {
        1
    }
}

#[cfg_attr(feature = "legacy-abi", unsafe(no_mangle))]
pub extern "C" fn jolt_wgpu_extension_bits() -> u64 {
    SUPPORTED_EXTENSIONS
}

abi!(jolt_wgpu_enable_extensions(ctx:i64,mask:u64) {
    if mask & !SUPPORTED_EXTENSIONS != 0 {
        return fail(-4, "unsupported extension bits");
    }
    with_ctx(ctx, |c| {
        if c.submissions > 0 {
            return fail(-7, "extensions cannot be enabled after first submission");
        }
        c.enabled_extensions = mask;
        Ok(0)
    })
});

#[cfg_attr(feature = "legacy-abi", unsafe(no_mangle))]
pub extern "C" fn jolt_wgpu_device_epoch(ctx: i64) -> u32 {
    let s = state();
    s.contexts.get(&ctx).map_or(0, |c| c.epoch)
}
abi!(jolt_wgpu_last_error(buf:*mut u8,cap:usize) {
    let e = lock(&ERROR);
    if cap > 0 { if buf.is_null() { return Ok(-1); } // Preserve the diagnostic being queried.
        let n = e.len().min(cap-1);
        unsafe { std::ptr::copy_nonoverlapping(e.as_ptr(),buf,n); *buf.add(n)=0; }
    } Ok(e.len() as i64)
});
abi!(jolt_wgpu_create_context(cfg:*const u8,cfg_len:usize) {
    let b = unsafe { bytes(cfg,cfg_len)? }; if b.len()!=24 || !matches!(u32at(b,0),1|2) { return fail(-7,"invalid context descriptor"); }
    let layout=u32at(b,0);
    #[cfg(feature="test-panic")]
    if u32at(b,4)==0x50414e49 { panic!("injected ABI panic"); }
    if u32at(b,4)!=0 || (layout==1 && u64at(b,16)!=0) { return fail(-7,"nonzero context reserved fields"); }
    let mut s=state();
    let (next,epoch)=s.next_handles()?;
    let ctx=Context::new(u64at(b,8), epoch, layout, u64at(b,16))?;
    s.next=next; s.device_epoch=epoch; s.contexts.insert(next,ctx); Ok(next)
});
abi!(jolt_wgpu_destroy_context(ctx:i64) { with_ctx(ctx,|c| {c.ensure_window_thread()?;Ok(0)})?; if state().contexts.remove(&ctx).is_none() { return fail(-1,"invalid context"); } Ok(0) });
abi!(jolt_wgpu_attach_surface(ctx:i64,kind:u32,width:u32,height:u32,handle:*const u8,handle_len:usize) {
    let b=unsafe { bytes(handle,handle_len)? };
    with_ctx(ctx,|c| {
        if kind == 1 && b.len() >= 4 && u32at(b,0)==2 {
            if c.layout != 2 || b.len()!=40 || u64at(b,32)!=0 { return fail(-7,"invalid layout-2 window descriptor"); }
            return c.with_surface(u32at(b,28),true,|c| c.attach(kind,width,height,b));
        }
        if c.layout == 2 && matches!(kind,2..=4) && b.len()==8 {
            if u32at(b,0)!=2 { return fail(-7,"invalid surface slot descriptor"); }
            return c.with_surface(u32at(b,4),kind==2,|c| match kind {
                2 => c.attach(2,width,height,&[]),
                3 if c.attached() => c.resize(width,height),
                4 if c.attached() => c.detach(),
                _ => fail(-11,"no surface attached"),
            });
        }
        c.attach(kind,width,height,b)
    })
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
    let b=unsafe {bytes(desc,desc_len)?};
    with_ctx(ctx,|c| {
        if b.len()!=24 || !matches!(u32at(b,0),1|2) || u32at(b,0)>c.layout {
            return fail(-7,"invalid texture descriptor size/version");
        }
        c.admit(res_id)?;
        let (w,h,mips)=(u32at(b,4),u32at(b,8),u32at(b,16));
        let samples=u32at(b,20);
        let code=u16at(b,12);
        let v2=u32at(b,0)==2;
        let format=format(code)?;
        let raw_usage=u16at(b,14);
        let persistent=v2 && raw_usage & 16!=0;
        let bits=if persistent {raw_usage & !16} else {raw_usage};
        let limit=c.device.limits().max_texture_dimension_2d;
        if w==0 || h==0 || mips==0 || mips>32-w.max(h).leading_zeros()
           || bits & !15!=0 || !(samples==1 || (samples==4 && v2 && mips==1 && matches!(bits,2|6)))
           || (!v2 && code>5) || (persistent && (samples!=1 || mips!=1 || bits & 2==0)) {
            return fail(-7,"invalid texture descriptor");
        }
        if w>limit || h>limit { return fail(-8,"texture dimensions exceed max_texture_dimension_2d"); }
        if !c.device.features().contains(format.required_features()) {
            return fail(-8,"texture format requires a feature absent from the enabled device");
        }
        c.check_samples(format,samples)?;
        let (bw,bh)=format.block_dimensions();
        if w%bw!=0 || h%bh!=0 {
            return fail(-7,"compressed texture base extent is not block aligned");
        }
        let block_bytes = format.block_copy_size(None).unwrap_or(4) as u64;
        let resident=(0..mips).map(|mip| {
            u64::from((w>>mip).max(1).div_ceil(bw)) * u64::from((h>>mip).max(1).div_ceil(bh)) * block_bytes * u64::from(samples)
        }).sum::<u64>();
        let used=c.texture_residency.values().sum::<u64>();
        if c.texture_budget!=0 && used.saturating_add(resident)>c.texture_budget {
            return fail(-8,"resource-budget-exceeded: texture residency");
        }
        let mut usage=if samples==1 {wgpu::TextureUsages::COPY_DST} else {wgpu::TextureUsages::empty()};
        for (bit,v) in [(1,wgpu::TextureUsages::COPY_SRC),(2,wgpu::TextureUsages::RENDER_ATTACHMENT),(4,wgpu::TextureUsages::TEXTURE_BINDING),(8,wgpu::TextureUsages::STORAGE_BINDING)] {if bits&bit!=0 {usage|=v;}}
        let scope=c.device.push_error_scope(wgpu::ErrorFilter::Validation);
        let t=c.device.create_texture(&wgpu::TextureDescriptor {label:None,size:wgpu::Extent3d{width:w,height:h,depth_or_array_layers:1},mip_level_count:mips,sample_count:samples,dimension:wgpu::TextureDimension::D2,format,usage,view_formats:&[]});
        Context::check(scope,-8)?;
        c.resources.insert(res_id,Resource::Texture(t));
        c.texture_residency.insert(res_id,resident);
        if format.is_compressed() { c.compressed_mips.insert(res_id, 0); }
        if persistent { c.persistent_targets.insert(res_id); }
        Ok(0)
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
    if b.len()<16 {return fail(-7,"short pipeline config");}
    let v2=u32at(b,0)==2;
    let source=if v2 {
        if b.len()<48 || !matches!(u32at(b,12),1|4) || b[16]>9 || b[17]>3 || (b[17]!=0 && b[9]!=2) ||
            b[18..24]!=[0;6] || b[28..48]!=[0;20] ||
            b.len()-48!=u32at(b,24) as usize {
            return fail(-7,"invalid layout-2 pipeline header");
        }
        &b[48..]
    } else {
        descriptor(&b[..16],16)?;
        &b[16..]
    };
    let kind=u32at(b,4);
    let builtin=v2 && matches!(kind,12..=23);
    let color=b[8];
    let depth=b[9];
    let color_valid=matches!(color,0..=5|255) || (v2 && matches!(color,7|8));
    let builtin_valid=!builtin || (source.is_empty() && color!=255 && b[11]==0
        && (kind!=16 || matches!(b[17],2|3))
        && (!matches!(kind,18..=21) || (depth==0 && u32at(b,12)==1)));
    if v2 && b[16]!=0 && (color==255 || matches!(kind,6|16|18..=21)) {
        return fail(-7,"blend mode on non-blending pipeline");
    }
    if (kind>6 && !builtin) || !builtin_valid || !color_valid || depth>if v2 {2} else {1}
        || b[10]>3 || b[11]>1 || (!v2 && b[12..16]!=[0;4]) || (depth==0 && b[10]!=0) {
        return fail(-7,"invalid pipeline config");
    }
    let wgsl=std::str::from_utf8(source).map_err(|e|(-6,e.to_string()))?;
    if wgsl.is_empty() && !builtin && !matches!(kind,2|3) {return fail(-6,"pipeline cfg must be followed by UTF-8 WGSL (W0a convention)");}
    with_ctx(ctx,|c| { if v2 && c.layout!=2 { return fail(-7,"layout-2 pipeline on layout-1 context"); } c.pipeline(res_id,b,wgsl) })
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
        if c.persistent_targets.contains(&res_id) { c.poisoned.insert(res_id); return fail(-7,"persistent targets require a revisioned render pass"); }
        if mip>=t.mip_level_count() {c.poisoned.insert(res_id);return fail(-7,"invalid mip");}
        let (w,h)=((t.width()>>mip).max(1),(t.height()>>mip).max(1));
        let Some(block_bytes)=t.format().block_copy_size(None).filter(|_| !t.format().is_depth_stencil_format() && t.sample_count()==1) else {
            c.poisoned.insert(res_id);
            return fail(-8,"depth or multisample upload unsupported");
        };
        let (bw,bh)=t.format().block_dimensions();
        let (cols,rows)=(w.div_ceil(bw),h.div_ceil(bh));
        let row_bytes=cols*block_bytes;
        if u64::from(row_bytes)*u64::from(rows)!=len as u64 {c.poisoned.insert(res_id);return fail(-7,"texture upload length mismatch");}
        let scope=c.device.push_error_scope(wgpu::ErrorFilter::Validation);
        c.queue.write_texture(wgpu::TexelCopyTextureInfo {texture:t,mip_level:mip,origin:wgpu::Origin3d::ZERO,aspect:wgpu::TextureAspect::All},b,wgpu::TexelCopyBufferLayout {offset:0,bytes_per_row:Some(row_bytes),rows_per_image:Some(rows)},wgpu::Extent3d{width:cols*bw,height:rows*bh,depth_or_array_layers:1});
        if let Err(e)=Context::check(scope,-8) {c.poisoned.insert(res_id);return Err(e);}
        if let Some(uploaded)=c.compressed_mips.get_mut(&res_id) { *uploaded |= 1 << mip; }
        Ok(0)
    })
});
fn validate_write_texture_region(
    persistent: bool,
    mip: u32,
    mip_count: u32,
    format: wgpu::TextureFormat,
    sample_count: u32,
    tex_w: u32,
    tex_h: u32,
    x: u32,
    y: u32,
    w: u32,
    h: u32,
    data_len: usize,
) -> Result<(u32, u32, u32, u32, u32)> {
    if persistent {
        return fail(-7, "persistent targets require a revisioned render pass");
    }
    if mip >= mip_count {
        return fail(-7, "invalid mip");
    }
    let Some(block_bytes) = format
        .block_copy_size(None)
        .filter(|_| !format.is_depth_stencil_format() && sample_count == 1)
    else {
        return fail(-8, "depth or multisample upload unsupported");
    };
    let (mw, mh) = ((tex_w >> mip).max(1), (tex_h >> mip).max(1));
    if w == 0
        || h == 0
        || x.checked_add(w).is_none_or(|end| end > mw)
        || y.checked_add(h).is_none_or(|end| end > mh)
    {
        return fail(-7, "texture region out of bounds");
    }
    let (bw, bh) = format.block_dimensions();
    if x % bw != 0 || y % bh != 0 || (x + w < mw && w % bw != 0) || (y + h < mh && h % bh != 0) {
        return fail(-7, "compressed texture region is not block aligned");
    }
    let (cols, rows) = (w.div_ceil(bw), h.div_ceil(bh));
    let row_bytes = cols * block_bytes;
    if u64::from(row_bytes) * u64::from(rows) != data_len as u64 {
        return fail(-7, "texture region upload length mismatch");
    }
    Ok((row_bytes, rows, cols * bw, rows * bh, block_bytes))
}

abi!(jolt_wgpu_write_texture_region(ctx:i64,res_id:u64,mip:u32,x:u32,y:u32,w:u32,h:u32,data:*const u8,len:usize) {
    let b=unsafe {bytes(data,len)?}; with_ctx(ctx,|c| {
        if c.enabled_extensions & EXT_WRITE_TEXTURE_REGION == 0 {
            return fail(-8,"write-texture-region extension not enabled on context");
        }
        let t=c.texture(res_id)?;
        let (row_bytes,rows,copy_w,copy_h,_)=match validate_write_texture_region(
            c.persistent_targets.contains(&res_id),
            mip,
            t.mip_level_count(),
            t.format(),
            t.sample_count(),
            t.width(),
            t.height(),
            x,y,w,h,len,
        ) {
            Ok(v)=>v,
            Err(e)=>{ c.poisoned.insert(res_id); return Err(e); }
        };
        let scope=c.device.push_error_scope(wgpu::ErrorFilter::Validation);
        c.queue.write_texture(
            wgpu::TexelCopyTextureInfo {texture:t,mip_level:mip,origin:wgpu::Origin3d{x,y,z:0},aspect:wgpu::TextureAspect::All},
            b,
            wgpu::TexelCopyBufferLayout {offset:0,bytes_per_row:Some(row_bytes),rows_per_image:Some(rows)},
            wgpu::Extent3d{width:copy_w,height:copy_h,depth_or_array_layers:1},
        );
        if let Err(e)=Context::check(scope,-8) { c.poisoned.insert(res_id); return Err(e); }
        // Partial region writes do not mark compressed full-mip readiness bits.
        Ok(0)
    })
});
abi!(jolt_wgpu_destroy_resource(ctx:i64,res_id:u64) {with_ctx(ctx,|c| {
    let resource=c.resources.remove(&res_id).ok_or_else(|| (-2,"unknown resource".into()))?;
    let texture_id=match resource { Resource::View{parent,..} => parent, _ => res_id };
    if !c.resources.contains_key(&texture_id)
        && !c.resources.values().any(|r| matches!(r,Resource::View{parent,..} if *parent==texture_id)) {
        c.compressed_mips.remove(&texture_id);
        c.persistent_targets.remove(&texture_id);
        c.target_revisions.remove(&texture_id);
        c.texture_residency.remove(&texture_id);
        c.poisoned.remove(&texture_id);
    }
    if res_id != texture_id { c.poisoned.remove(&res_id); }
    Ok(0)
})});
abi!(jolt_wgpu_submit_frame(ctx:i64,cmd:*const u8,cmd_len:usize) {
    let b=unsafe {bytes(cmd,cmd_len)?}; let frame=replay::decode(b)?;
    with_ctx(ctx,|c|c.with_surface(frame.surface_slot,false,|c|replay::submit(c,&frame)))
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
        if let Some((req_id,seq,epoch))=facts.completed_watermark {
            snapshot.extend(events::encode_completed(req_id,seq,epoch));
        }
        if let Some(lost)=&facts.device_lost {snapshot.extend(lost);}
        let n=snapshot.len(); let result=unsafe {output(buf,cap,&snapshot)?};
        if cap>=n {c.events.clear();facts.ordinary.clear();facts.completed_watermark=None;facts.device_lost=None;} Ok(result)
    })
});
#[cfg(feature = "simulator-gates")]
unsafe extern "C" {
    fn chez_test_poll_hold();
}
#[cfg(any(test, feature = "test-readback"))]
abi!(jolt_wgpu_test_readback(ctx:i64,res_id:u64,mip:u32,x:u32,y:u32,w:u32,h:u32,buf:*mut u8,cap:usize) {
    with_ctx(ctx,|c|c.readback(res_id,mip,x,y,w,h,buf,cap))
});
#[cfg(test)]
pub fn test_adapter_info(ctx: i64) -> wgpu::AdapterInfo {
    state().contexts[&ctx].test_adapter_info()
}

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

    #[test]
    fn write_texture_region_validation_rules() {
        use wgpu::TextureFormat as F;
        // Valid RGBA8 sub-rect
        let ok = validate_write_texture_region(
            false,
            0,
            1,
            F::Rgba8Unorm,
            1,
            64,
            64,
            4,
            8,
            16,
            12,
            16 * 12 * 4,
        );
        assert_eq!(ok.unwrap(), (64, 12, 16, 12, 4));
        // Persistent target -> -7
        assert_eq!(
            validate_write_texture_region(true, 0, 1, F::Rgba8Unorm, 1, 64, 64, 0, 0, 4, 4, 64)
                .unwrap_err()
                .0,
            -7
        );
        // Bad mip -> -7
        assert_eq!(
            validate_write_texture_region(false, 1, 1, F::Rgba8Unorm, 1, 64, 64, 0, 0, 4, 4, 64)
                .unwrap_err()
                .0,
            -7
        );
        // Depth formats -> -8
        assert_eq!(
            validate_write_texture_region(false, 0, 1, F::Depth32Float, 1, 64, 64, 0, 0, 4, 4, 64)
                .unwrap_err()
                .0,
            -8
        );
        assert_eq!(
            validate_write_texture_region(
                false,
                0,
                1,
                F::Depth24PlusStencil8,
                1,
                64,
                64,
                0,
                0,
                4,
                4,
                64
            )
            .unwrap_err()
            .0,
            -8
        );
        // Multisample -> -8
        assert_eq!(
            validate_write_texture_region(false, 0, 1, F::Rgba8Unorm, 4, 64, 64, 0, 0, 4, 4, 64)
                .unwrap_err()
                .0,
            -8
        );
        // Zero extent -> -7
        assert_eq!(
            validate_write_texture_region(false, 0, 1, F::Rgba8Unorm, 1, 64, 64, 0, 0, 0, 4, 0)
                .unwrap_err()
                .0,
            -7
        );
        assert_eq!(
            validate_write_texture_region(false, 0, 1, F::Rgba8Unorm, 1, 64, 64, 0, 0, 4, 0, 0)
                .unwrap_err()
                .0,
            -7
        );
        // OOB and u32 overflow -> -7
        assert_eq!(
            validate_write_texture_region(false, 0, 1, F::Rgba8Unorm, 1, 64, 64, 60, 0, 8, 4, 128)
                .unwrap_err()
                .0,
            -7
        );
        assert_eq!(
            validate_write_texture_region(
                false,
                0,
                1,
                F::Rgba8Unorm,
                1,
                64,
                64,
                u32::MAX,
                0,
                4,
                4,
                64
            )
            .unwrap_err()
            .0,
            -7
        );
        // Length mismatch -> -7
        assert_eq!(
            validate_write_texture_region(false, 0, 1, F::Rgba8Unorm, 1, 64, 64, 0, 0, 4, 4, 60)
                .unwrap_err()
                .0,
            -7
        );
        // Compressed BC7: unaligned origin or interior extent -> -7
        assert_eq!(
            validate_write_texture_region(false, 0, 2, F::Bc7RgbaUnorm, 1, 16, 16, 2, 0, 4, 4, 16)
                .unwrap_err()
                .0,
            -7
        );
        assert_eq!(
            validate_write_texture_region(false, 0, 2, F::Bc7RgbaUnorm, 1, 16, 16, 0, 0, 6, 4, 32)
                .unwrap_err()
                .0,
            -7
        );
        // Compressed BC7: aligned valid region -> Ok
        assert_eq!(
            validate_write_texture_region(
                false,
                0,
                2,
                F::Bc7RgbaUnorm,
                1,
                16,
                16,
                4,
                4,
                8,
                8,
                4 * 16
            )
            .unwrap(),
            (32, 2, 8, 8, 16)
        );
        // Compressed BC7: edge-clamped sub-block mip (2x2 at mip 3 of 16x16) -> Ok
        assert_eq!(
            validate_write_texture_region(false, 3, 4, F::Bc7RgbaUnorm, 1, 16, 16, 0, 0, 2, 2, 16)
                .unwrap(),
            (16, 1, 4, 4, 16)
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
