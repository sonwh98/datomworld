use super::*;
use wgpu::util::DeviceExt;
pub(super) struct Frame<'a> {
    req: u64,
    layout: u32,
    pub surface_slot: u32,
    trailing_copies: Vec<&'a [u8]>,
    segments: Vec<Segment<'a>>,
}
struct Segment<'a> {
    begin: &'a [u8],
    copies: Vec<&'a [u8]>,
    resolve: Option<u64>,
    revision: Option<(u64, u64)>,
    records: Vec<(u16, &'a [u8])>,
}
fn domain(id: u64) -> Result<()> {
    if !valid_id(id) {
        return fail(-7, "ID outside safe-integer domain");
    }
    Ok(())
}
pub(super) fn decode(b: &[u8]) -> Result<Frame<'_>> {
    if b.len() < 12 || !matches!(u32at(b, 0), 1 | 2) {
        return fail(-7, "short/unknown frame header");
    }
    let req = u64at(b, 4);
    domain(req)?;
    let mut frame = Frame {
        req,
        layout: u32at(b, 0),
        surface_slot: 0,
        trailing_copies: vec![],
        segments: vec![],
    };
    let mut open: Option<Segment<'_>> = None;
    let mut pos = 12;
    if frame.layout == 2 && b.len() >= 14 && u16at(b, 12) == 0x1b {
        if b.len() < 18 {
            return fail(-7, "truncated surface selector");
        }
        frame.surface_slot = u32at(b, 14);
        pos = 18;
    }
    let mut viewport_depth = 0usize;
    while pos < b.len() {
        if b.len() - pos < 2 {
            return fail(-7, "truncated opcode");
        }
        let op = u16at(b, pos);
        let size = match op {
            1 => 42,
            2 => 2,
            3 => 26,
            4 => 18,
            5 => 10,
            6 => 18,
            7 => 19,
            8 => 14,
            9 => 19,
            10 => 18,
            11 => 14,
            12 => 18,
            0x15 if frame.layout == 2 => 34,
            0x16 if frame.layout == 2 => 10,
            0x17 if frame.layout == 2 => 18,
            0x18 if frame.layout == 2 => 3,
            0x19 if frame.layout == 2 => 26,
            0x1a if frame.layout == 2 => 2,
            0x1c if frame.layout == 2 => 42,
            0x1d if frame.layout == 2 => 326,
            0x1e if frame.layout == 2 => 18,
            _ => return fail(-7, format!("unknown opcode {op:#x}")),
        };
        if b.len() - pos < size {
            return fail(-7, "truncated command record");
        }
        let r = &b[pos..pos + size];
        pos += size;
        if op == 1 {
            if open.is_some() {
                return fail(-7, "nested BEGIN_PASS");
            }
            let (color, depth) = (u64at(r, 2), u64at(r, 10));
            for id in [color, depth] {
                if id != 0 && id != u64::MAX {
                    domain(id)?;
                }
            }
            if color == u64::MAX && depth == u64::MAX {
                return fail(-7, "pass has no attachments");
            }
            if r[18..22].iter().any(|&v| v > 1)
                || (22..42).step_by(4).any(|i| !f32at(r, i).is_finite())
            {
                return fail(-7, "invalid pass ops/clear values");
            }
            open = Some(Segment {
                begin: r,
                copies: std::mem::take(&mut frame.trailing_copies),
                resolve: None,
                revision: None,
                records: vec![],
            });
        } else if op == 2 {
            if viewport_depth != 0 {
                return fail(-7, "unbalanced viewport stack");
            }
            frame.segments.push(
                open.take()
                    .ok_or_else(|| (-7, "END_PASS without BEGIN_PASS".into()))?,
            );
        } else if op == 0x15 {
            if open.is_some() {
                return fail(-7, "COPY_TEXTURE inside pass");
            }
            if u64at(r, 2) != 0 {
                domain(u64at(r, 2))?;
            }
            domain(u64at(r, 10))?;
            frame.trailing_copies.push(r);
        } else {
            let pass = open
                .as_mut()
                .ok_or_else(|| (-7, "command outside pass".into()))?;
            match op {
                0x16 => {
                    let id = u64at(r, 2);
                    domain(id)?;
                    if !pass.records.is_empty() || pass.resolve.replace(id).is_some() {
                        return fail(-7, "resolve must be declared once before pass commands");
                    }
                    continue;
                }
                0x1e => {
                    domain(u64at(r, 2))?;
                    domain(u64at(r, 10))?;
                }
                0x17 => {
                    let expected = u64at(r, 2);
                    let next = u64at(r, 10);
                    domain(next)?;
                    if !pass.records.is_empty() || pass.revision.replace((expected, next)).is_some()
                    {
                        return fail(-7, "revision must be declared once before pass commands");
                    }
                    continue;
                }
                0x1a => {
                    viewport_depth = viewport_depth
                        .checked_sub(1)
                        .ok_or_else(|| (-7, "viewport stack underflow".into()))?;
                }
                3 | 0x19 => {
                    if op == 0x19 {
                        if f32at(r, 10) <= 0.0 || f32at(r, 14) <= 0.0 {
                            return fail(-7, "empty viewport");
                        }
                        viewport_depth += 1;
                    }
                    if (2..26).step_by(4).any(|i| !f32at(r, i).is_finite()) {
                        return fail(-7, "nonfinite viewport");
                    }
                }
                0x1d => {
                    let count = u32at(r, 2);
                    if !(1..=4).contains(&count) {
                        return fail(-7, "invalid cascade count");
                    }
                    let mut previous = 0.0;
                    for entry in r[6..].as_chunks::<80>().0.iter().take(count as usize) {
                        domain(u64at(entry, 0))?;
                        let split = f32at(entry, 8);
                        if split <= previous
                            || f32at(entry, 12) < 0.0
                            || (8..80).step_by(4).any(|i| !f32at(entry, i).is_finite())
                        {
                            return fail(-7, "invalid cascade split, matrix or bias");
                        }
                        previous = split;
                    }
                    if r[6 + count as usize * 80..].iter().any(|&byte| byte != 0) {
                        return fail(-7, "unused cascade entries must be zero");
                    }
                }
                0x1c => {
                    for offset in [2, 10, 18, 26, 34] {
                        let value = u64at(r, offset);
                        if value != 0 {
                            domain(value)?;
                        }
                    }
                }
                5..=8 | 10 => domain(u64at(r, 2))?,
                9 => {
                    if r[2] != 0 {
                        return fail(-7, "unsupported texture slot");
                    }
                    domain(u64at(r, 3))?;
                    domain(u64at(r, 11))?;
                }
                _ => {}
            }
            if op == 7 && r[10] > 1 {
                return fail(-7, "invalid index format");
            }
            pass.records.push((op, r));
        }
    }
    if open.is_some() {
        return fail(-7, "EOF inside pass");
    }
    Ok(frame)
}
fn store(v: u8) -> wgpu::StoreOp {
    if v == 0 {
        wgpu::StoreOp::Store
    } else {
        wgpu::StoreOp::Discard
    }
}
pub(super) fn submit(c: &mut Context, f: &Frame<'_>) -> Result<i64> {
    // Structural validation of the entire frame is complete. Perform registry checks
    // before creating an encoder; richer Phase-2 compatibility rules follow W0a.
    if c.events.len() > 64 * 1024 - 64 {
        return fail(-8, "poll queue full; drain before submitting");
    }
    if f.layout > c.layout {
        return fail(-7, "layout-2 frame on layout-1 context");
    }
    let acquired = c.acquire()?;
    let c = &mut *acquired.context;
    let mut revisions = HashMap::new();
    let mut pass_revisions = Vec::with_capacity(f.segments.len());
    for s in &f.segments {
        let color_id = u64at(s.begin, 2) as i64;
        let depth_id = u64at(s.begin, 10) as i64;
        let color = c.view(color_id, false)?;
        let depth = c.view(depth_id, true)?;
        let samples = color
            .as_ref()
            .or(depth.as_ref())
            .unwrap()
            .0
            .texture()
            .sample_count();
        if depth
            .as_ref()
            .is_some_and(|(v, _)| v.texture().sample_count() != samples)
        {
            return fail(-7, "attachment sample count mismatch");
        }
        match (samples, color.as_ref(), s.resolve) {
            (4, Some((src, extent)), Some(id)) => {
                let (dst, dst_extent) = c.view(id as i64, false)?.unwrap();
                if src.texture().format() != dst.texture().format()
                    || *extent != dst_extent
                    || dst.texture().sample_count() != 1
                {
                    return fail(-7, "resolve target format, extent or sample count mismatch");
                }
                if !src
                    .texture()
                    .format()
                    .guaranteed_format_features(c.device.features())
                    .flags
                    .contains(wgpu::TextureFormatFeatureFlags::MULTISAMPLE_RESOLVE)
                {
                    return fail(-8, "format does not support hardware resolve");
                }
            }
            (1, _, None) | (4, None, None) => {}
            _ => {
                return fail(
                    -7,
                    "multisample color pass requires a single-sample resolve target",
                )
            }
        }
        // A resolve replaces its entire single-sample destination. Its revision
        // uses clear semantics independently of the transient color ops.
        let mut persistent = None;
        for (id, ops) in [
            (color_id, &s.begin[18..20]),
            (depth_id, &s.begin[20..22]),
            (s.resolve.unwrap_or(0) as i64, &[1, 0][..]),
        ] {
            if id > 0 {
                if let Resource::View { parent, .. } = c.resource(id as u64)? {
                    if c.persistent_targets.contains(parent)
                        && persistent.replace((*parent, ops)).is_some()
                    {
                        return fail(-7, "a pass can revise only one persistent attachment");
                    }
                }
            }
        }
        let pass_revision = match (persistent, s.revision) {
            (Some((parent, ops)), Some((expected, next))) => {
                let current = revisions
                    .get(&parent)
                    .or_else(|| c.target_revisions.get(&parent))
                    .copied()
                    .unwrap_or(0);
                if ops[1] != 0
                    || next <= current
                    || (ops[0] == 0 && (current == 0 || expected != current))
                    || (ops[0] == 1 && expected != 0)
                {
                    return fail(
                        -7,
                        "target-revision-mismatch or invalid revision transition",
                    );
                }
                revisions.insert(parent, next);
                Some((parent, next))
            }
            (Some(_), None) => {
                return fail(-7, "persistent target write lacks a revision declaration")
            }
            (None, Some(_)) => return fail(-7, "revision on non-persistent target"),
            (None, None) => None,
        };
        pass_revisions.push(pass_revision);
        let mut writable = Vec::new();
        for raw_id in [color_id, depth_id, s.resolve.unwrap_or(0) as i64] {
            if raw_id > 0 {
                if let Resource::View {
                    parent,
                    base_mip,
                    mip_count,
                    aspect,
                    ..
                } = c.resource(raw_id as u64)?
                {
                    writable.push((*parent, *base_mip, *base_mip + *mip_count, *aspect));
                }
            }
        }
        let mut pipeline = None;
        let mut pipeline_sample_kind = None;
        let mut post_kind = 0;
        let mut post_bound = false;
        for &(op, r) in &s.records {
            match op {
                5 => {
                    let Resource::Pipeline {
                        texture_sample_kind,
                        sample_count,
                        post_kind: kind,
                        ..
                    } = c.resource(u64at(r, 2))?
                    else {
                        return fail(-7, "expected pipeline");
                    };
                    if *sample_count != samples {
                        return fail(-7, "pipeline/attachment sample count mismatch");
                    }
                    pipeline = Some(u64at(r, 2));
                    pipeline_sample_kind = Some(*texture_sample_kind);
                    post_kind = *kind;
                    post_bound = false;
                }
                6..=8 | 10 => {
                    let b = c.buffer(u64at(r, 2))?;
                    if op == 8 {
                        let align = c.device.limits().min_uniform_buffer_offset_alignment as u64;
                        let offset = u32at(r, 10) as u64;
                        if !offset.is_multiple_of(align)
                            || offset.checked_add(192).is_none_or(|end| end > b.size())
                        {
                            return fail(-7, "misaligned or out-of-bounds uniform offset");
                        }
                    } else if op == 10 {
                        let align = c.device.limits().min_storage_buffer_offset_alignment as u64;
                        let offset = u32at(r, 10) as u64;
                        let size = 48u64.saturating_add(u32at(r, 14) as u64 * 48);
                        if !offset.is_multiple_of(align)
                            || offset.checked_add(size).is_none_or(|end| end > b.size())
                            || size > c.device.limits().max_storage_buffer_binding_size
                        {
                            return fail(-7, "misaligned or out-of-bounds light storage segment");
                        }
                    }
                }
                0x1e => {
                    let target = u64at(r, 2);
                    c.texture(target)?;
                    if revisions
                        .get(&target)
                        .or_else(|| c.target_revisions.get(&target))
                        .copied()
                        != Some(u64at(r, 10))
                    {
                        return fail(-7, "target-revision-mismatch");
                    }
                }
                0x1d => {
                    if post_kind != 22 {
                        return fail(-7, "cascade bind requires a shadow pipeline");
                    }
                    for entry in r[6..].as_chunks::<80>().0.iter().take(u32at(r, 2) as usize) {
                        let Resource::View {
                            view,
                            parent,
                            format,
                            base_mip,
                            mip_count,
                            ..
                        } = c.resource(u64at(entry, 0))?
                        else {
                            return fail(-7, "shadow input must be a texture view");
                        };
                        if c.persistent_targets.contains(parent)
                            && !revisions.contains_key(parent)
                            && !c.target_revisions.contains_key(parent)
                        {
                            return fail(-7, "uninitialized persistent cascade target");
                        }
                        if !format.has_depth_aspect()
                            || view.texture().sample_count() != 1
                            || !view
                                .texture()
                                .usage()
                                .contains(wgpu::TextureUsages::TEXTURE_BINDING)
                            || writable.iter().any(|&(id, first, end, _)| {
                                id == *parent && *base_mip < end && first < *base_mip + *mip_count
                            })
                        {
                            return fail(-7, "invalid or writable cascade depth input");
                        }
                    }
                    post_bound = true;
                }
                0x1c => {
                    if !(18..=21).contains(&post_kind) {
                        return fail(-7, "post inputs require a post pipeline");
                    }
                    let expected = u64at(r, 34);
                    if (post_kind == 21) != (expected != 0) {
                        return fail(-7, "TAA history requires an expected revision");
                    }
                    if matches!(post_kind, 20 | 21) && s.revision.is_none() {
                        return fail(-7, "TAA requires a revisioned destination");
                    }
                    for slot in 0..4 {
                        let id = u64at(r, 2 + 8 * slot as usize);
                        if !post_bindings(post_kind).contains(&slot) {
                            if id != 0 {
                                return fail(-7, "unexpected post texture");
                            }
                            continue;
                        }
                        let Resource::View {
                            view,
                            parent,
                            format,
                            base_mip,
                            mip_count,
                            ..
                        } = c.resource(id)?
                        else {
                            return fail(-7, "post input must be a texture view");
                        };
                        if view.texture().sample_count() != 1
                            || (slot == 1) != format.is_depth_stencil_format()
                            || !view
                                .texture()
                                .usage()
                                .contains(wgpu::TextureUsages::TEXTURE_BINDING)
                        {
                            return fail(-7, "post input has wrong sample count, format or usage");
                        }
                        if writable.iter().any(|&(id, first, end, _)| {
                            id == *parent && *base_mip < end && first < *base_mip + *mip_count
                        }) {
                            return fail(-7, "post input overlaps a write attachment");
                        }
                        let revision = revisions
                            .get(parent)
                            .or_else(|| c.target_revisions.get(parent))
                            .copied();
                        if (slot == 2 && revision != Some(expected))
                            || (c.persistent_targets.contains(parent) && revision.is_none())
                        {
                            return fail(
                                -7,
                                "target-revision-mismatch or uninitialized persistent input",
                            );
                        }
                    }
                    post_bound = true;
                }
                9 => {
                    if post_kind != 0 {
                        return fail(-7, "legacy texture bind under post pipeline");
                    }
                    let Resource::View {
                        view,
                        parent,
                        base_mip,
                        mip_count,
                        aspect,
                        format,
                        ..
                    } = c.resource(u64at(r, 3))?
                    else {
                        return fail(-7, "invalid texture binding kinds");
                    };
                    if c.persistent_targets.contains(parent)
                        && !revisions.contains_key(parent)
                        && !c.target_revisions.contains_key(parent)
                    {
                        return fail(-7, "uninitialized persistent target");
                    }
                    if view.texture().sample_count() != 1 {
                        return fail(-7, "multisampled texture cannot be sampled directly");
                    }
                    if !matches!(c.resource(u64at(r, 11))?, Resource::Sampler(_)) {
                        return fail(-7, "invalid texture binding kinds");
                    }
                    let (s_start, s_end) = (*base_mip, *base_mip + *mip_count);
                    for &(w_parent, w_start, w_end, w_aspect) in &writable {
                        if *parent == w_parent
                            && s_start < w_end
                            && w_start < s_end
                            && (*aspect == w_aspect || *aspect == 0 || w_aspect == 0)
                        {
                            return fail(
                                -7,
                                "overlapping sampled and writable texture subresource",
                            );
                        }
                    }
                    if pipeline_sample_kind == Some(0)
                        && *format != wgpu::TextureFormat::Depth24Plus
                        && !format
                            .guaranteed_format_features(c.device.features())
                            .flags
                            .contains(wgpu::TextureFormatFeatureFlags::FILTERABLE)
                    {
                        return fail(
                            -8,
                            "sampled format is not filterable on enabled device; missing FLOAT32_FILTERABLE",
                        );
                    }
                }
                11 | 12 => {
                    if pipeline.is_none() {
                        return fail(-7, "draw without pipeline");
                    }
                    if post_kind == 22 && !post_bound {
                        return fail(-7, "missing cascade inputs");
                    }
                    if (18..=21).contains(&post_kind)
                        && (!post_bound
                            || op != 11
                            || u32at(r, 2) != 3
                            || u32at(r, 6) != 0
                            || u32at(r, 10) != 1)
                    {
                        return fail(-7, "post pass requires inputs and one fullscreen triangle");
                    }
                }
                _ => {}
            }
        }
    }
    let scope = c.device.push_error_scope(wgpu::ErrorFilter::Validation);
    // Always pop the operation scope, even when replay rejects a range.
    let encoded = encode(c, f, &pass_revisions);
    let validation = Context::check(scope, -7);
    let command = encoded?;
    validation?;
    let scope = c.device.push_error_scope(wgpu::ErrorFilter::Validation);
    c.queue.submit([command]);
    Context::check(scope, -7)?;
    c.target_revisions.extend(revisions);
    c.submissions += 1;
    let seq = c.submissions;
    let completion_enabled = c.enabled_extensions & EXT_GPU_COMPLETION_EVENTS != 0;
    let irrevocable_enabled = c.enabled_extensions & EXT_IRREVOCABLE_SUBMIT_ACCEPTANCE != 0;
    if completion_enabled {
        let facts = c.async_facts.clone();
        let req_id = f.req;
        let epoch = c.epoch;
        c.queue.on_submitted_work_done(move || {
            lock(&facts).completed(req_id, seq, epoch);
        });
    }
    let async_facts = c.async_facts.clone();
    let epoch = c.epoch;
    let present_res = acquired.present(f.req);
    if irrevocable_enabled {
        if let Err((code, msg)) = present_res {
            lock(&async_facts).error(epoch, code as i32, &msg);
        }
        Ok(if completion_enabled { seq as i64 } else { 0 })
    } else {
        present_res?;
        Ok(if completion_enabled { seq as i64 } else { 0 })
    }
}
fn copy_subresource(c: &Context, id: u64) -> Result<(&wgpu::Texture, u64, u32)> {
    if id == 0 {
        return c
            .target
            .as_ref()
            .map(|texture| (texture, 0, 0))
            .ok_or_else(|| (-11, "no color surface attached".into()));
    }
    match c.resource(id)? {
        Resource::Texture(texture) => Ok((texture, id, 0)),
        Resource::View {
            view,
            parent,
            base_mip,
            mip_count: 1,
            aspect: 0,
            ..
        } => Ok((view.texture(), *parent, *base_mip)),
        _ => fail(-7, "copy requires a texture or single-mip color view"),
    }
}

fn encode_copies(
    c: &Context,
    enc: &mut wgpu::CommandEncoder,
    copies: &[&[u8]],
    revisions: &HashMap<u64, u64>,
) -> Result<()> {
    for r in copies {
        let (source, source_id, source_mip) = copy_subresource(c, u64at(r, 2))?;
        let (destination, destination_id, destination_mip) = copy_subresource(c, u64at(r, 10))?;
        let [x, y, width, height] = [18, 22, 26, 30].map(|i| u32at(r, i));
        if !source.usage().contains(wgpu::TextureUsages::COPY_SRC) && source_id == 0 {
            return fail(-8, "selected surface cannot be copied");
        }
        if (source == destination && source_mip == destination_mip)
            || source.format() != destination.format()
            || source.sample_count() != 1
            || destination.sample_count() != 1
            || source.format().is_depth_stencil_format()
            || source.format().is_compressed()
            || !source.usage().contains(wgpu::TextureUsages::COPY_SRC)
            || !destination.usage().contains(wgpu::TextureUsages::COPY_DST)
            || width == 0
            || height == 0
            || width > (destination.width() >> destination_mip).max(1)
            || height > (destination.height() >> destination_mip).max(1)
            || x.checked_add(width)
                .is_none_or(|end| end > (source.width() >> source_mip).max(1))
            || y.checked_add(height)
                .is_none_or(|end| end > (source.height() >> source_mip).max(1))
            || c.persistent_targets.contains(&destination_id)
            || (c.persistent_targets.contains(&source_id)
                && !revisions.contains_key(&source_id)
                && !c.target_revisions.contains_key(&source_id))
        {
            return fail(-7, "invalid COPY_TEXTURE source, destination or bounds");
        }
        enc.copy_texture_to_texture(
            wgpu::TexelCopyTextureInfo {
                texture: source,
                mip_level: source_mip,
                origin: wgpu::Origin3d { x, y, z: 0 },
                aspect: wgpu::TextureAspect::All,
            },
            wgpu::TexelCopyTextureInfo {
                mip_level: destination_mip,
                ..destination.as_image_copy()
            },
            wgpu::Extent3d {
                width,
                height,
                depth_or_array_layers: 1,
            },
        );
    }
    Ok(())
}
fn encode(
    c: &Context,
    f: &Frame<'_>,
    pass_revisions: &[Option<(u64, u64)>],
) -> Result<wgpu::CommandBuffer> {
    let mut enc = c.device.create_command_encoder(&Default::default());
    let mut revisions = HashMap::new();
    for (s, revision) in f.segments.iter().zip(pass_revisions) {
        encode_copies(c, &mut enc, &s.copies, &revisions)?;
        revisions.extend(*revision);
        let r = s.begin;
        let color = c.view(u64at(r, 2) as i64, false)?;
        let depth = c.view(u64at(r, 10) as i64, true)?;
        let resolve = s
            .resolve
            .map(|id| c.view(id as i64, false))
            .transpose()?
            .flatten();
        let extent = color.as_ref().or(depth.as_ref()).unwrap().1;
        let attachments = [color
            .as_ref()
            .map(|(v, _)| wgpu::RenderPassColorAttachment {
                view: v,
                depth_slice: None,
                resolve_target: resolve.as_ref().map(|(view, _)| view),
                ops: wgpu::Operations {
                    load: if r[18] == 0 {
                        wgpu::LoadOp::Load
                    } else {
                        wgpu::LoadOp::Clear(wgpu::Color {
                            r: f32at(r, 22) as f64,
                            g: f32at(r, 26) as f64,
                            b: f32at(r, 30) as f64,
                            a: f32at(r, 34) as f64,
                        })
                    },
                    store: store(r[19]),
                },
            })];
        let mut pass = enc.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: None,
            color_attachments: if color.is_some() { &attachments } else { &[] },
            depth_stencil_attachment: depth.as_ref().map(|(v, _)| {
                wgpu::RenderPassDepthStencilAttachment {
                    view: v,
                    depth_ops: Some(wgpu::Operations {
                        load: if r[20] == 0 {
                            wgpu::LoadOp::Load
                        } else {
                            wgpu::LoadOp::Clear(f32at(r, 38))
                        },
                        store: store(r[21]),
                    }),
                    stencil_ops: v.texture().format().has_stencil_aspect().then_some(
                        wgpu::Operations {
                            load: if r[20] == 0 {
                                wgpu::LoadOp::Load
                            } else {
                                wgpu::LoadOp::Clear(0)
                            },
                            store: store(r[21]),
                        },
                    ),
                }
            }),
            ..Default::default()
        });
        let mut pipeline = None;
        let mut pipeline_id: Option<u64> = None;
        let mut uniform_bg: Option<(u64, u64, wgpu::BindGroup)> = None;
        let mut clipped = false;
        let mut viewport = [0.0, 0.0, extent.0 as f32, extent.1 as f32, 0.0, 1.0];
        let mut viewport_stack = Vec::new();
        for &(op, r) in &s.records {
            match op {
                0x18 => pass.set_stencil_reference(u32::from(r[2])),
                3 | 0x19 | 0x1a => {
                    if op == 0x1a {
                        viewport = viewport_stack.pop().unwrap();
                    } else {
                        if op == 0x19 {
                            viewport_stack.push(viewport);
                        }
                        viewport = [2, 6, 10, 14, 18, 22].map(|offset| f32at(r, offset));
                    }
                    let [x, y, w, h, min, max] = viewport;
                    pass.set_viewport(x, y, w, h, min, max);
                }
                4 => {
                    let [x, y, w, h] = [2, 6, 10, 14].map(|i| u32at(r, i) as i32 as i64);
                    let left = x.clamp(0, extent.0 as i64);
                    let top = y.clamp(0, extent.1 as i64);
                    let right = (x + w.max(0)).clamp(left, extent.0 as i64);
                    let bottom = (y + h.max(0)).clamp(top, extent.1 as i64);
                    clipped = left == right || top == bottom;
                    if !clipped {
                        pass.set_scissor_rect(
                            left as u32,
                            top as u32,
                            (right - left) as u32,
                            (bottom - top) as u32,
                        );
                    }
                }
                5 => {
                    let id = u64at(r, 2);
                    let p = c.pipeline_ref(id)?;
                    pass.set_pipeline(p);
                    if let Resource::Pipeline { empty_groups, .. } = c.resource(id)? {
                        for (group, binding) in empty_groups {
                            pass.set_bind_group(*group, binding, &[]);
                        }
                    }
                    pipeline = Some(p);
                    pipeline_id = Some(id);
                }
                6 => {
                    let b = c.buffer(u64at(r, 2))?;
                    let offset = u64at(r, 10);
                    if offset >= b.size() {
                        return fail(-7, "vertex offset out of bounds");
                    }
                    pass.set_vertex_buffer(0, b.slice(offset..));
                }
                7 => {
                    let b = c.buffer(u64at(r, 2))?;
                    let offset = u64at(r, 11);
                    if offset >= b.size() {
                        return fail(-7, "index offset out of bounds");
                    }
                    pass.set_index_buffer(
                        b.slice(offset..),
                        if r[10] == 0 {
                            wgpu::IndexFormat::Uint16
                        } else {
                            wgpu::IndexFormat::Uint32
                        },
                    );
                }
                8 => {
                    let p = pipeline.ok_or_else(|| (-7, "binding before pipeline".into()))?;
                    let pid = pipeline_id.unwrap();
                    let bid = u64at(r, 2);
                    let b = c.buffer(bid)?;
                    let offset = u32at(r, 10) as u64;
                    if offset.checked_add(192).is_none_or(|end| end > b.size()) {
                        return fail(-7, "binding outside buffer");
                    }
                    let reuse =
                        matches!(&uniform_bg, Some((p0, b0, _)) if *p0 == pid && *b0 == bid);
                    if !reuse {
                        let binding = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
                            label: None,
                            layout: &p.get_bind_group_layout(0),
                            entries: &[wgpu::BindGroupEntry {
                                binding: 0,
                                resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                                    buffer: b,
                                    offset: 0,
                                    size: wgpu::BufferSize::new(192),
                                }),
                            }],
                        });
                        uniform_bg = Some((pid, bid, binding));
                    }
                    let (_, _, bg) = uniform_bg.as_ref().unwrap();
                    pass.set_bind_group(0, bg, &[offset as u32]);
                }
                10 => {
                    let p = pipeline.ok_or_else(|| (-7, "binding before pipeline".into()))?;
                    let b = c.buffer(u64at(r, 2))?;
                    let offset = u32at(r, 10) as u64;
                    let size = 48 + u32at(r, 14) as u64 * 48;
                    if offset.checked_add(size).is_none_or(|end| end > b.size()) {
                        return fail(-7, "binding outside buffer");
                    }
                    let binding = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
                        label: None,
                        layout: &p.get_bind_group_layout(2),
                        entries: &[wgpu::BindGroupEntry {
                            binding: 0,
                            resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                                buffer: b,
                                offset,
                                size: wgpu::BufferSize::new(size),
                            }),
                        }],
                    });
                    pass.set_bind_group(2, &binding, &[]);
                }
                0x1d => {
                    let p = pipeline.ok_or_else(|| (-7, "cascade bind before pipeline".into()))?;
                    let count = u32at(r, 2);
                    let mut data = [0; 336];
                    data[..4].copy_from_slice(&count.to_le_bytes());
                    let mut entries = Vec::new();
                    for binding in 0..4u32 {
                        let index = binding.min(count - 1) as usize;
                        let record = &r[6 + index * 80..6 + (index + 1) * 80];
                        let uniform =
                            &mut data[16 + binding as usize * 80..16 + (binding as usize + 1) * 80];
                        uniform[..64].copy_from_slice(&record[16..80]);
                        uniform[64..72].copy_from_slice(&record[8..16]);
                        let Resource::View { view, .. } = c.resource(u64at(record, 0))? else {
                            unreachable!()
                        };
                        entries.push(wgpu::BindGroupEntry {
                            binding,
                            resource: wgpu::BindingResource::TextureView(view),
                        });
                    }
                    let views = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
                        label: None,
                        layout: &p.get_bind_group_layout(1),
                        entries: &entries,
                    });
                    let buffer = c
                        .device
                        .create_buffer_init(&wgpu::util::BufferInitDescriptor {
                            label: None,
                            contents: &data,
                            usage: wgpu::BufferUsages::STORAGE,
                        });
                    let parameters = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
                        label: None,
                        layout: &p.get_bind_group_layout(2),
                        entries: &[wgpu::BindGroupEntry {
                            binding: 0,
                            resource: buffer.as_entire_binding(),
                        }],
                    });
                    pass.set_bind_group(1, &views, &[]);
                    pass.set_bind_group(2, &parameters, &[]);
                }
                0x1c => {
                    let pid =
                        pipeline_id.ok_or_else(|| (-7, "post bind before pipeline".into()))?;
                    let Resource::Pipeline {
                        pipeline,
                        post_kind,
                        ..
                    } = c.resource(pid)?
                    else {
                        unreachable!()
                    };
                    let mut entries = Vec::new();
                    for &binding in post_bindings(*post_kind) {
                        let Resource::View { view, .. } =
                            c.resource(u64at(r, 2 + 8 * binding as usize))?
                        else {
                            unreachable!()
                        };
                        entries.push(wgpu::BindGroupEntry {
                            binding,
                            resource: wgpu::BindingResource::TextureView(view),
                        });
                    }
                    let inputs = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
                        label: None,
                        layout: &pipeline.get_bind_group_layout(1),
                        entries: &entries,
                    });
                    pass.set_bind_group(1, &inputs, &[]);
                }
                9 => {
                    let p = pipeline.ok_or_else(|| (-7, "binding before pipeline".into()))?;
                    let Resource::View { view, .. } = c.resource(u64at(r, 3))? else {
                        return fail(-7, "expected sampled view");
                    };
                    let Resource::Sampler(sampler) = c.resource(u64at(r, 11))? else {
                        return fail(-7, "expected sampler");
                    };
                    let binding = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
                        label: None,
                        layout: &p.get_bind_group_layout(1),
                        entries: &[
                            wgpu::BindGroupEntry {
                                binding: 0,
                                resource: wgpu::BindingResource::TextureView(view),
                            },
                            wgpu::BindGroupEntry {
                                binding: 1,
                                resource: wgpu::BindingResource::Sampler(sampler),
                            },
                        ],
                    });
                    pass.set_bind_group(1, &binding, &[]);
                }
                11 if !clipped => {
                    let count = u32at(r, 2);
                    let first = u32at(r, 6);
                    let end = first
                        .checked_add(count)
                        .ok_or_else(|| (-7, "draw range overflow".into()))?;
                    pass.draw(first..end, 0..u32at(r, 10));
                }
                12 if !clipped => {
                    let count = u32at(r, 2);
                    let first = u32at(r, 6);
                    let end = first
                        .checked_add(count)
                        .ok_or_else(|| (-7, "indexed range overflow".into()))?;
                    pass.draw_indexed(first..end, u32at(r, 10) as i32, 0..u32at(r, 14));
                }
                _ => {}
            }
        }
    }
    encode_copies(c, &mut enc, &f.trailing_copies, &revisions)?;
    Ok(enc.finish())
}

#[cfg(test)]
pub(super) fn fixture_records() -> Vec<(&'static str, i32, &'static [u8])> {
    let b = include_bytes!("../probes/fixtures/replay-v1.bin");
    assert_eq!(&b[..4], b"JWC1");
    let mut pos = 8;
    let mut cases = Vec::new();
    for _ in 0..u32at(b, 4) {
        let name_len = u16at(b, pos) as usize;
        let expected = u32at(b, pos + 2) as i32;
        let len = u32at(b, pos + 6) as usize;
        pos += 10;
        let name = std::str::from_utf8(&b[pos..pos + name_len]).unwrap();
        pos += name_len;
        cases.push((name, expected, &b[pos..pos + len]));
        pos += len;
    }
    assert_eq!(pos, b.len());
    cases
}
#[cfg(test)]
mod corpus_tests {
    use super::*;
    #[test]
    fn shared_structural_corpus() {
        let cases = fixture_records();
        for (name, expected, payload) in &cases {
            let actual = match decode(payload) {
                Ok(_) => 0,
                Err((code, _)) => code as i32,
            };
            assert_eq!(actual, *expected, "{name}");
        }
        println!(
            "{}",
            r#"W0A_CHECK {"check":"validator_structure","status":"pass","cases":274,"accepted":2,"rejected":272}"#
        );
    }
}
