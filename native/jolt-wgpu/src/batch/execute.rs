//! Executor of the U0 batch shape model. `batch.rs` holds the ABI entries.
//!
//! The complete batch is planned into a transaction first. Nothing reaches the queue
//! until every command has passed validation, so a refused batch leaves committed state
//! unchanged. One batch records into one command buffer and performs at most one queue
//! submission: one submission crosses once.
#![allow(clippy::too_many_arguments)]
use super::decode::{
    Bind, BindRow, BindingDecl, Kind, Op, Pass, Program, PutBuffer, PutTexture, Readback,
    RenderStep, Surface, Upload, VertexDecl,
};
use super::*;
use std::collections::{HashSet, VecDeque};

pub(super) enum Resource {
    Buffer {
        buffer: wgpu::Buffer,
        usage: u32,
    },
    Texture {
        texture: wgpu::Texture,
        code: u8,
        format: wgpu::TextureFormat,
        usage: u32,
    },
    Program(ProgramObjects),
}

#[derive(Clone)]
pub(super) struct ProgramObjects {
    module: wgpu::ShaderModule,
    groups: Vec<wgpu::BindGroupLayout>,
    decls: Vec<BindingDecl>,
    vertex: Vec<VertexDecl>,
}

/// Pipelines are interned on first use by program and complete draw state.
#[derive(Clone, PartialEq, Eq, Hash)]
pub(super) struct PipelineKey {
    program: u64,
    color: Option<u8>,
    depth: Option<u8>,
    samples: u32,
    compare: u8,
    write: u8,
    blend: u8,
}

/// A symbolic surface slot bound by `attach_surface` and configured in-band.
pub(super) struct Slot {
    pub generation: u32,
    pub format: u8,
    pub target: Option<wgpu::Texture>,
}

/// Device limits the seam converts through before any narrowing.
pub(super) struct Limits {
    pub uniform: u32,
    pub storage: u32,
    pub texture: u32,
    pub buffer: u64,
}

/// One staged readback waiting for its mapping.
pub(super) struct PendingReadback {
    pub request: u64,
    pub buffer: wgpu::Buffer,
    pub bytes: u64,
    pub stride: u32,
    pub row_bytes: u32,
    pub rows: u32,
    pub format: u8,
    pub width: u32,
    pub height: u32,
    pub offset: u64,
}

/// A mapping whose callback has fired. `poll_facts` copies it out.
pub(super) struct Mapping {
    pub readback: PendingReadback,
    pub epoch: u32,
    pub status: std::result::Result<(), String>,
}

/// Host callbacks only deposit here. They never enter the context directly.
#[derive(Default)]
pub(super) struct Inbox {
    pub completed: Vec<(u64, u32)>,
    pub lost: Vec<(u32, String)>,
    pub mapped: VecDeque<Mapping>,
    pub errors: Vec<(i32, String)>,
}

/// An owned snapshot of a texture resource.
struct TexInfo {
    texture: wgpu::Texture,
    code: u8,
    format: wgpu::TextureFormat,
    usage: u32,
    mips: u32,
    samples: u32,
    width: u32,
    height: u32,
}

impl TexInfo {
    fn mip_extent(&self, mip: u8) -> (u32, u32) {
        ((self.width >> mip).max(1), (self.height >> mip).max(1))
    }
}

/// The surface a presenting pass resolved its slot and generation to.
struct SurfaceTarget {
    texture: wgpu::Texture,
    code: u8,
    format: wgpu::TextureFormat,
    width: u32,
    height: u32,
}

/// Everything one batch creates. It is merged into the context only on success.
pub(super) struct Transaction {
    encoder: Option<wgpu::CommandEncoder>,
    resources: Vec<(u64, Resource)>,
    released: HashSet<u64>,
    pipelines: HashMap<PipelineKey, wgpu::RenderPipeline>,
    slots: HashMap<u32, Slot>,
    staging: Vec<wgpu::Buffer>,
    readbacks: Vec<PendingReadback>,
    /// Requests of the commands that put work on the queue: passes, readbacks, and
    /// puts whose initial bytes ride the submission.
    requests: Vec<u64>,
    /// (request, slot, generation, probe hook: fail presentation after acceptance).
    present: Option<(u64, u8, u32, bool)>,
    has_pass: bool,
    has_work: bool,
}

impl Transaction {
    fn new(c: &Context) -> Self {
        Self {
            encoder: Some(c.device.create_command_encoder(&Default::default())),
            resources: Vec::new(),
            released: HashSet::new(),
            pipelines: HashMap::new(),
            slots: HashMap::new(),
            staging: Vec::new(),
            readbacks: Vec::new(),
            requests: Vec::new(),
            present: None,
            has_pass: false,
            has_work: false,
        }
    }

    fn encoder(&mut self) -> &mut wgpu::CommandEncoder {
        self.encoder.as_mut().expect("open encoder")
    }
}

/// Plans and executes one batch. `Err` carries the request of the offending command.
pub(super) fn execute(
    c: &mut Context,
    commands: &[Command],
) -> std::result::Result<(), (u64, Refusal)> {
    if c.facts.bytes > STALL_PENDING_BYTES {
        return Err((
            0,
            Refusal::new(
                CAPACITY,
                REASON_CAPACITY,
                "pending facts exceed the stall bound; drain with poll_facts, then retry the identical batch",
            ),
        ));
    }
    let mut tx = Transaction::new(c);
    let scope = c.device.push_error_scope(wgpu::ErrorFilter::Validation);
    let planned = commands.iter().try_for_each(|command| {
        apply(c, &mut tx, command).map_err(|refusal| (command.request, refusal))
    });
    let finished = planned.map(|()| tx.encoder.take().expect("open encoder").finish());
    let rejected = pollster::block_on(scope.pop());
    let buffer = match (finished, rejected) {
        (Ok(buffer), None) => buffer,
        (Err(failure), _) => return Err(failure),
        (Ok(_), Some(error)) => {
            return Err((
                0,
                Refusal::new(
                    REFUSED,
                    REASON_VALIDATION,
                    format!("wgpu rejected the batch: {error}"),
                ),
            ));
        }
    };
    if !tx.has_work {
        commit(c, &mut tx);
        return Ok(());
    }
    let sequence = c.sequence.checked_add(1).ok_or_else(|| {
        (
            0,
            Refusal::new(CAPACITY, REASON_CAPACITY, "sequence exhausted"),
        )
    })?;
    let validation = c.device.push_error_scope(wgpu::ErrorFilter::Validation);
    let memory = c.device.push_error_scope(wgpu::ErrorFilter::OutOfMemory);
    let internal = c.device.push_error_scope(wgpu::ErrorFilter::Internal);
    c.queue.submit([buffer]);
    let internal = pollster::block_on(internal.pop());
    let memory = pollster::block_on(memory.pop());
    let validation = pollster::block_on(validation.pop());
    if let Some(error) = validation {
        return Err((
            0,
            Refusal::new(
                REFUSED,
                REASON_VALIDATION,
                format!("wgpu rejected the submission: {error}"),
            ),
        ));
    }
    if let Some(error) = internal.or(memory) {
        let detail = bound(
            &format!("dispatch attempted, acceptance unproven: {error}"),
            DETAIL_CAP,
        );
        c.isolated = Some(detail.clone());
        for &request in &tx.requests {
            c.facts.push(Fact::text(
                FACT_ACCEPTANCE_UNKNOWN,
                request,
                c.epoch,
                REASON_INTERNAL,
                &detail,
            ));
        }
        return Err((0, Refusal::new(ACCEPTANCE_UNKNOWN, REASON_INTERNAL, detail)));
    }
    // The submission index is known: acceptance is irrevocable from here on, whatever
    // presentation does next.
    c.sequence = sequence;
    let epoch = c.epoch;
    commit(c, &mut tx);
    for &request in &tx.requests {
        c.facts.push(Fact::new(
            FACT_SUBMITTED,
            request,
            epoch,
            pair_bytes(sequence),
        ));
    }
    if let Some((request, slot, generation, fail)) = tx.present {
        let mut payload = vec![slot];
        payload.extend(generation.to_le_bytes());
        payload.extend([
            if fail { RESULT_FAILED } else { RESULT_OK },
            MILESTONE_NONE,
            if fail { REASON_INTERNAL } else { 0 },
        ]);
        c.facts
            .push(Fact::new(FACT_PRESENTED, request, epoch, payload));
    }
    for readback in std::mem::take(&mut tx.readbacks) {
        c.awaiting.push((readback.request, epoch));
        c.staging += readback.bytes;
        let buffer = readback.buffer.clone();
        let inbox = c.inbox.clone();
        buffer
            .slice(..)
            .map_async(wgpu::MapMode::Read, move |status| {
                lock(&inbox).mapped.push_back(Mapping {
                    readback,
                    epoch,
                    status: status.map_err(|e| e.to_string()),
                });
            });
    }
    let inbox = c.inbox.clone();
    c.queue
        .on_submitted_work_done(move || lock(&inbox).completed.push((sequence, epoch)));
    drop(tx);
    Ok(())
}

fn commit(c: &mut Context, tx: &mut Transaction) {
    for (id, resource) in std::mem::take(&mut tx.resources) {
        if matches!(resource, Resource::Program(_)) {
            c.pipelines.retain(|key, _| key.program != id);
        }
        c.resources.insert(id, resource);
    }
    for id in &tx.released {
        c.resources.remove(id);
        c.pipelines.retain(|key, _| key.program != *id);
    }
    c.pipelines.extend(std::mem::take(&mut tx.pipelines));
    for (slot, state) in std::mem::take(&mut tx.slots) {
        c.slots.insert(slot, state);
    }
}

fn resource<'a>(c: &'a Context, tx: &'a Transaction, id: u64) -> VResult<&'a Resource> {
    if let Some((_, resource)) = tx.resources.iter().rev().find(|(key, _)| *key == id) {
        return Ok(resource);
    }
    if tx.released.contains(&id) {
        return refuse(
            REASON_INVALID,
            format!("resource {id} was released in this batch"),
        );
    }
    c.resources
        .get(&id)
        .ok_or_else(|| Refusal::new(REFUSED, REASON_INVALID, format!("unknown resource {id}")))
}

/// The buffer and the model's usage bits it was created with.
fn buffer_res(c: &Context, tx: &Transaction, id: u64) -> VResult<(wgpu::Buffer, u32)> {
    match resource(c, tx, id)? {
        Resource::Buffer { buffer, usage } => Ok((buffer.clone(), *usage)),
        _ => refuse(REASON_INVALID, format!("resource {id} is not a buffer")),
    }
}

fn texture_res(c: &Context, tx: &Transaction, id: u64) -> VResult<TexInfo> {
    let Resource::Texture {
        texture,
        code,
        format,
        usage,
    } = resource(c, tx, id)?
    else {
        return refuse(REASON_INVALID, format!("resource {id} is not a texture"));
    };
    Ok(TexInfo {
        texture: texture.clone(),
        code: *code,
        format: *format,
        usage: *usage,
        mips: texture.mip_level_count(),
        samples: texture.sample_count(),
        width: texture.width(),
        height: texture.height(),
    })
}

fn slot<'a>(c: &'a Context, tx: &'a Transaction, slot: u8) -> Option<&'a Slot> {
    tx.slots
        .get(&u32::from(slot))
        .or_else(|| c.slots.get(&u32::from(slot)))
}

/// A mapped-at-creation staging buffer holding a copy of the caller's bytes.
fn stage(c: &Context, tx: &mut Transaction, bytes: &[u8]) -> wgpu::Buffer {
    let buffer = c.device.create_buffer(&wgpu::BufferDescriptor {
        label: None,
        size: bytes.len() as u64,
        usage: wgpu::BufferUsages::COPY_SRC,
        mapped_at_creation: true,
    });
    buffer.get_mapped_range_mut(..).copy_from_slice(bytes);
    buffer.unmap();
    tx.staging.push(buffer.clone());
    tx.has_work = true;
    buffer
}

fn apply(c: &mut Context, tx: &mut Transaction, command: &Command) -> VResult<()> {
    if command.epoch != c.epoch {
        return refuse(
            REASON_STALE,
            format!(
                "command epoch {} is not the active epoch {}",
                command.epoch, c.epoch
            ),
        );
    }
    match &command.kind {
        Kind::Surface(s) => apply_surface(c, tx, s),
        Kind::PutBuffer(b) => apply_buffer(c, tx, command.request, b),
        Kind::PutTexture(t) => apply_texture(c, tx, command.request, t),
        Kind::Release(id) => {
            resource(c, tx, *id)?;
            tx.resources.retain(|(key, _)| *key != *id);
            tx.released.insert(*id);
            Ok(())
        }
        Kind::Program(p) => apply_program(c, tx, p),
        Kind::Pass(p) => apply_pass(c, tx, command.request, p),
        Kind::Readback(r) => apply_readback(c, tx, command.request, r),
    }
}

fn apply_surface(c: &mut Context, tx: &mut Transaction, s: &Surface) -> VResult<()> {
    let current = slot(c, tx, s.slot).ok_or_else(|| {
        Refusal::new(
            REFUSED,
            REASON_INVALID,
            format!("no surface is attached to slot {}", s.slot),
        )
    })?;
    let (generation, format) = (current.generation, current.format);
    if s.action == 2 {
        tx.slots.insert(
            u32::from(s.slot),
            Slot {
                generation,
                format,
                target: None,
            },
        );
        return Ok(());
    }
    if s.generation <= generation {
        return refuse(
            REASON_STALE,
            format!(
                "surface generation {} does not exceed {generation}",
                s.generation
            ),
        );
    }
    if s.width == 0 || s.height == 0 {
        return refuse(REASON_INVALID, "surface extent must be nonzero");
    }
    if s.width > c.limits.texture || s.height > c.limits.texture {
        return refuse(
            REASON_UNSUPPORTED,
            "surface extent exceeds the enabled limit",
        );
    }
    let format = format_of(s.format)?;
    if !format
        .guaranteed_format_features(c.features)
        .allowed_usages
        .contains(wgpu::TextureUsages::RENDER_ATTACHMENT)
    {
        return refuse(
            REASON_UNSUPPORTED,
            "surface format is not renderable on enabled device",
        );
    }
    let target = c.device.create_texture(&wgpu::TextureDescriptor {
        label: Some("batch surface"),
        size: wgpu::Extent3d {
            width: s.width,
            height: s.height,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
        view_formats: &[],
    });
    tx.slots.insert(
        u32::from(s.slot),
        Slot {
            generation: s.generation,
            format: s.format,
            target: Some(target),
        },
    );
    Ok(())
}

fn apply_buffer(c: &mut Context, tx: &mut Transaction, request: u64, b: &PutBuffer) -> VResult<()> {
    let usage = buffer_usage(b.usage)?;
    if b.size == 0 || b.size > c.limits.buffer {
        return refuse(
            REASON_CAPACITY,
            "buffer size is zero or exceeds max_buffer_size",
        );
    }
    if !b.data.len().is_multiple_of(4) || b.data.len() as u64 > b.size {
        return refuse(
            REASON_INVALID,
            "buffer data must be 4-byte aligned and fit the buffer",
        );
    }
    let buffer = c.device.create_buffer(&wgpu::BufferDescriptor {
        label: None,
        size: b.size,
        usage,
        mapped_at_creation: false,
    });
    if !b.data.is_empty() {
        let staging = stage(c, tx, &b.data);
        tx.encoder()
            .copy_buffer_to_buffer(&staging, 0, &buffer, 0, b.data.len() as u64);
        // The initial bytes ride the queue: acceptance is reported for them.
        tx.requests.push(request);
    }
    // A put after a release in the same batch rebinds the name: it must survive commit.
    tx.released.remove(&b.id);
    tx.resources.push((
        b.id,
        Resource::Buffer {
            buffer,
            usage: b.usage,
        },
    ));
    Ok(())
}

fn apply_texture(
    c: &mut Context,
    tx: &mut Transaction,
    request: u64,
    t: &PutTexture,
) -> VResult<()> {
    let usage = texture_usage(t.usage)?;
    let format = format_of(t.format)?;
    if t.width == 0
        || t.height == 0
        || t.mips == 0
        || u32::from(t.mips) > 32 - t.width.max(t.height).leading_zeros()
    {
        return refuse(REASON_INVALID, "texture extent or mip count");
    }
    if u64::from(t.width) > u64::from(c.limits.texture)
        || u64::from(t.height) > u64::from(c.limits.texture)
    {
        return refuse(
            REASON_UNSUPPORTED,
            "texture dimensions exceed max_texture_dimension_2d",
        );
    }
    if !c.features.contains(format.required_features()) {
        return refuse(
            REASON_UNSUPPORTED,
            "texture format requires a feature absent from the enabled device",
        );
    }
    let features = format.guaranteed_format_features(c.features);
    if !features.allowed_usages.contains(usage) {
        return refuse(
            REASON_UNSUPPORTED,
            "texture usage is not supported for this format on enabled device",
        );
    }
    if t.samples == 4
        && !features
            .flags
            .contains(wgpu::TextureFormatFeatureFlags::MULTISAMPLE_X4)
    {
        return refuse(
            REASON_UNSUPPORTED,
            "format does not support 4x multisampling on enabled device",
        );
    }
    if t.samples == 4 && (t.mips != 1 || t.usage & TEX_RENDER == 0) {
        return refuse(
            REASON_INVALID,
            "a 4x multisample texture needs one mip and render-attachment usage",
        );
    }
    let texture = c.device.create_texture(&wgpu::TextureDescriptor {
        label: None,
        size: wgpu::Extent3d {
            width: t.width,
            height: t.height,
            depth_or_array_layers: 1,
        },
        mip_level_count: u32::from(t.mips),
        sample_count: u32::from(t.samples),
        dimension: wgpu::TextureDimension::D2,
        format,
        usage,
        view_formats: &[],
    });
    tx.resources.push((
        t.id,
        Resource::Texture {
            texture,
            code: t.format,
            format,
            usage: t.usage,
        },
    ));
    if !t.data.is_empty() {
        upload_texture(
            c,
            tx,
            t.id,
            0,
            [0, 0],
            [t.width, t.height],
            t.bytes_per_row,
            &t.data,
        )?;
        // The initial bytes ride the queue: acceptance is reported for them.
        tx.requests.push(request);
    }
    // A put after a release in the same batch rebinds the name: it must survive commit.
    tx.released.remove(&t.id);
    Ok(())
}

fn apply_program(c: &mut Context, tx: &mut Transaction, p: &Program) -> VResult<()> {
    if let Err(error) = naga::front::wgsl::parse_str(&p.wgsl) {
        let detail = bound(&error.emit_to_string(&p.wgsl), DETAIL_CAP);
        return Err(Refusal::new(REFUSED, REASON_INVALID, detail));
    }
    let groups = (0..=p.bindings.iter().map(|d| d.group).max().unwrap_or(0))
        .map(|group| {
            let entries: Vec<_> = p
                .bindings
                .iter()
                .filter(|d| d.group == group)
                .map(|d| {
                    Ok(wgpu::BindGroupLayoutEntry {
                        binding: u32::from(d.binding),
                        visibility: stages(d.visibility)?,
                        ty: binding_type(d)?,
                        count: None,
                    })
                })
                .collect::<VResult<_>>()?;
            Ok(c.device
                .create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                    label: None,
                    entries: &entries,
                }))
        })
        .collect::<VResult<Vec<_>>>()?;
    for vertex in &p.vertex {
        if vertex.stride == 0
            || vertex
                .attrs
                .iter()
                .any(|(_, offset, _)| *offset >= vertex.stride)
        {
            return refuse(
                REASON_INVALID,
                "vertex attribute lies outside its buffer stride",
            );
        }
    }
    let module = c.device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: None,
        source: wgpu::ShaderSource::Wgsl(p.wgsl.clone().into()),
    });
    // A put after a release in the same batch rebinds the name: it must survive commit.
    tx.released.remove(&p.id);
    tx.resources.push((
        p.id,
        Resource::Program(ProgramObjects {
            module,
            groups,
            decls: p.bindings.clone(),
            vertex: p.vertex.clone(),
        }),
    ));
    Ok(())
}

fn apply_pass(c: &mut Context, tx: &mut Transaction, request: u64, p: &Pass) -> VResult<()> {
    // Probe hook: prove that the boundary contains a panic.
    if p.panic {
        panic!("injected batch panic");
    }
    if tx.has_pass {
        return refuse(REASON_INVALID, "a batch carries at most one pass");
    }
    for upload in &p.uploads {
        match upload {
            Upload::Buffer { id, offset, data } => {
                let (buffer, usage) = buffer_res(c, tx, *id)?;
                if usage & BUF_COPY_DST == 0 {
                    return refuse(REASON_UNSUPPORTED, "buffer upload requires copy-dst usage");
                }
                if !offset.is_multiple_of(4) || !data.len().is_multiple_of(4) {
                    return refuse(
                        REASON_INVALID,
                        "buffer upload offset and length must be multiples of 4",
                    );
                }
                if offset
                    .checked_add(data.len() as u64)
                    .is_none_or(|end| end > buffer.size())
                {
                    return refuse(REASON_INVALID, "buffer upload lies outside the buffer");
                }
                if !data.is_empty() {
                    let staging = stage(c, tx, data);
                    tx.encoder().copy_buffer_to_buffer(
                        &staging,
                        0,
                        &buffer,
                        *offset,
                        data.len() as u64,
                    );
                }
            }
            Upload::Texture {
                id,
                mip,
                origin,
                extent,
                bytes_per_row,
                data,
            } => upload_texture(c, tx, *id, *mip, *origin, *extent, *bytes_per_row, data)?,
        }
    }
    let targets_surface = p
        .steps
        .iter()
        .any(|step| step.color.as_ref().is_some_and(|target| target.surface));
    let surface = match p.slot {
        Some((slot, generation)) => {
            if !p.present && !targets_surface {
                return refuse(
                    REASON_INVALID,
                    "pass names a surface slot without presenting or targeting it",
                );
            }
            Some(resolve_surface(c, tx, slot, generation)?)
        }
        None => {
            if p.present || targets_surface {
                return refuse(
                    REASON_INVALID,
                    "a surface target or presentation needs the pass to name its slot and generation",
                );
            }
            None
        }
    };
    for step in &p.steps {
        encode_step(c, tx, step, surface.as_ref())?;
    }
    tx.has_pass = true;
    tx.has_work = true;
    tx.requests.push(request);
    if p.present {
        let (slot, generation) = p.slot.expect("checked above");
        tx.present = Some((request, slot, generation, p.fail_present));
    }
    Ok(())
}

fn resolve_surface(
    c: &Context,
    tx: &Transaction,
    slot_id: u8,
    generation: u32,
) -> VResult<SurfaceTarget> {
    let state = slot(c, tx, slot_id).ok_or_else(|| {
        Refusal::new(
            REFUSED,
            REASON_INVALID,
            format!("no surface is attached to slot {slot_id}"),
        )
    })?;
    if state.generation != generation {
        return refuse(
            REASON_STALE,
            format!(
                "pass targets surface generation {generation} but slot {slot_id} is at generation {}",
                state.generation
            ),
        );
    }
    let texture = state
        .target
        .clone()
        .ok_or_else(|| Refusal::new(REFUSED, REASON_STALE, "surface slot is detached"))?;
    let format = format_of(state.format)?;
    Ok(SurfaceTarget {
        width: texture.width(),
        height: texture.height(),
        texture,
        code: state.format,
        format,
    })
}

/// Copies a texture subresource in. The caller's rows are repacked into the 256-byte
/// staging stride the copy requires.
#[allow(clippy::too_many_arguments)]
fn upload_texture(
    c: &Context,
    tx: &mut Transaction,
    id: u64,
    mip: u8,
    origin: [u32; 2],
    extent: [u32; 2],
    bytes_per_row: u32,
    data: &[u8],
) -> VResult<()> {
    let info = texture_res(c, tx, id)?;
    if info.usage & TEX_COPY_DST == 0 {
        return refuse(REASON_UNSUPPORTED, "texture upload requires copy-dst usage");
    }
    if info.samples != 1 || info.format.is_depth_stencil_format() {
        return refuse(
            REASON_UNSUPPORTED,
            "depth or multisample upload unsupported",
        );
    }
    if u32::from(mip) >= info.mips {
        return refuse(REASON_INVALID, "invalid mip");
    }
    let (width, height) = info.mip_extent(mip);
    let [x, y] = origin;
    let [w, h] = extent;
    if w == 0
        || h == 0
        || x.checked_add(w).is_none_or(|end| end > width)
        || y.checked_add(h).is_none_or(|end| end > height)
    {
        return refuse(
            REASON_INVALID,
            "texture upload region is outside the subresource",
        );
    }
    let (block_w, block_h) = info.format.block_dimensions();
    if !x.is_multiple_of(block_w) || !y.is_multiple_of(block_h) {
        return refuse(REASON_INVALID, "texture upload origin is not block aligned");
    }
    let block_bytes = u64::from(info.format.block_copy_size(None).unwrap_or(4));
    let columns = u64::from(w.div_ceil(block_w));
    let row_bytes = columns * block_bytes;
    if u64::from(bytes_per_row) < row_bytes {
        return refuse(REASON_INVALID, "upload row is narrower than a texture row");
    }
    let rows = u64::from(h.div_ceil(block_h));
    let needed = (rows - 1) * u64::from(bytes_per_row) + row_bytes;
    if (data.len() as u64) < needed {
        return refuse(REASON_INVALID, "upload is shorter than its declared layout");
    }
    let stride = row_bytes.div_ceil(256) * 256;
    let mut packed = vec![0u8; (stride * rows) as usize];
    for row in 0..rows as usize {
        let from = row * bytes_per_row as usize;
        let to = row * stride as usize;
        packed[to..to + row_bytes as usize].copy_from_slice(&data[from..from + row_bytes as usize]);
    }
    let staging = stage(c, tx, &packed);
    tx.encoder().copy_buffer_to_texture(
        wgpu::TexelCopyBufferInfo {
            buffer: &staging,
            layout: wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(stride as u32),
                rows_per_image: Some(rows as u32),
            },
        },
        wgpu::TexelCopyTextureInfo {
            texture: &info.texture,
            mip_level: u32::from(mip),
            origin: wgpu::Origin3d { x, y, z: 0 },
            aspect: wgpu::TextureAspect::All,
        },
        wgpu::Extent3d {
            width: columns as u32 * block_w,
            height: rows as u32 * block_h,
            depth_or_array_layers: 1,
        },
    );
    Ok(())
}

/// One render step: its attachments, then its ops in order. A sampled subresource may
/// not overlap one the same step writes.
fn encode_step(
    c: &mut Context,
    tx: &mut Transaction,
    step: &RenderStep,
    surface: Option<&SurfaceTarget>,
) -> VResult<()> {
    if step.ops.is_empty() {
        return refuse(REASON_INVALID, "render step has no ops");
    }
    let mut views: Vec<wgpu::TextureView> = Vec::new();
    // (resource, mip, is the depth attachment)
    let mut writable: Vec<(u64, u32, bool)> = Vec::new();
    let mut samples = 0u32;
    let mut color_format = None;
    let mut depth_format = None;
    let color = match &step.color {
        Some(target) => {
            let (texture, code, format, usage, mips, sample_count) = if target.surface {
                match surface {
                    Some(surface) => (
                        surface.texture.clone(),
                        surface.code,
                        surface.format,
                        TEX_RENDER | TEX_COPY_SRC,
                        1,
                        1,
                    ),
                    None => {
                        return refuse(
                            REASON_INVALID,
                            "color target is the surface but the pass names no slot",
                        );
                    }
                }
            } else {
                let info = texture_res(c, tx, target.id)?;
                (
                    info.texture,
                    info.code,
                    info.format,
                    info.usage,
                    info.mips,
                    info.samples,
                )
            };
            if u32::from(target.mip) >= mips {
                return refuse(REASON_INVALID, "color target mip is outside the texture");
            }
            if usage & TEX_RENDER == 0
                || !format
                    .guaranteed_format_features(c.features)
                    .allowed_usages
                    .contains(wgpu::TextureUsages::RENDER_ATTACHMENT)
            {
                return refuse(
                    REASON_UNSUPPORTED,
                    "color format is not renderable on enabled device",
                );
            }
            samples = sample_count;
            views.push(texture.create_view(&wgpu::TextureViewDescriptor {
                base_mip_level: u32::from(target.mip),
                mip_level_count: Some(1),
                ..Default::default()
            }));
            writable.push((target.id, u32::from(target.mip), false));
            color_format = Some(code);
            let index = views.len() - 1;
            Some((
                index,
                load_color(target.load, target.clear)?,
                store_op(target.store)?,
            ))
        }
        None => None,
    };
    let depth = match &step.depth {
        Some(target) => {
            let info = texture_res(c, tx, target.id)?;
            if !info.format.has_depth_aspect() {
                return refuse(REASON_INVALID, "a depth attachment must be a depth format");
            }
            if info.usage & TEX_RENDER == 0 {
                return refuse(
                    REASON_UNSUPPORTED,
                    "a depth attachment requires render-attachment usage",
                );
            }
            if samples != 0 && info.samples != samples {
                return refuse(REASON_INVALID, "attachment sample count mismatch");
            }
            views.push(info.texture.create_view(&Default::default()));
            writable.push((target.id, 0, true));
            depth_format = Some(info.code);
            let index = views.len() - 1;
            Some((
                index,
                info.format.has_stencil_aspect(),
                load_depth(target.load, target.clear)?,
                store_op(target.store)?,
            ))
        }
        None => None,
    };
    if color.is_none() && depth.is_none() {
        return refuse(REASON_INVALID, "render step has no attachments");
    }
    let colors: Vec<_> = color
        .map(|(index, load, store)| {
            Some(wgpu::RenderPassColorAttachment {
                view: &views[index],
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations { load, store },
            })
        })
        .into_iter()
        .collect();
    let depth_attachment =
        depth.map(
            |(index, stencil, load, store)| wgpu::RenderPassDepthStencilAttachment {
                view: &views[index],
                depth_ops: Some(wgpu::Operations { load, store }),
                stencil_ops: stencil.then_some(wgpu::Operations {
                    load: wgpu::LoadOp::Clear(0),
                    store: wgpu::StoreOp::Store,
                }),
            },
        );
    // The step holds the encoder; the transaction stays free for interned pipelines.
    let mut encoder = tx.encoder.take().expect("open encoder");
    {
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: None,
            color_attachments: &colors,
            depth_stencil_attachment: depth_attachment,
            ..Default::default()
        });
        for op in &step.ops {
            encode_op(
                c,
                tx,
                &mut pass,
                op,
                color_format,
                depth_format,
                samples,
                &writable,
            )?;
        }
    }
    tx.encoder = Some(encoder);
    Ok(())
}

#[allow(clippy::too_many_arguments)]
fn encode_op(
    c: &mut Context,
    tx: &mut Transaction,
    pass: &mut wgpu::RenderPass<'_>,
    op: &Op,
    color_format: Option<u8>,
    depth_format: Option<u8>,
    samples: u32,
    writable: &[(u64, u32, bool)],
) -> VResult<()> {
    let program = match resource(c, tx, op.program)? {
        Resource::Program(program) => program.clone(),
        _ => {
            return refuse(
                REASON_INVALID,
                format!("resource {} is not a program", op.program),
            )
        }
    };
    if op.blend != 0 {
        let Some(code) = color_format else {
            return refuse(REASON_INVALID, "blend on a step without a color target");
        };
        if !format_of(code)?
            .guaranteed_format_features(c.features)
            .flags
            .contains(wgpu::TextureFormatFeatureFlags::BLENDABLE)
        {
            return refuse(
                REASON_UNSUPPORTED,
                "color format is not blendable on enabled device; missing FLOAT32_BLENDABLE",
            );
        }
    }
    if !op.fs.is_empty() && color_format.is_none() {
        return refuse(
            REASON_INVALID,
            "a fragment entry point needs a color target",
        );
    }
    let key = PipelineKey {
        program: op.program,
        color: color_format,
        depth: depth_format,
        samples,
        compare: op.compare,
        write: op.write,
        blend: op.blend,
    };
    let pipeline = match tx.pipelines.get(&key).or_else(|| c.pipelines.get(&key)) {
        Some(pipeline) => pipeline.clone(),
        None => {
            let pipeline = build_pipeline(c, &key, op, &program)?;
            tx.pipelines.insert(key, pipeline.clone());
            pipeline
        }
    };
    pass.set_pipeline(&pipeline);
    for group in 0..program.groups.len() {
        let (bound, offsets) = bind_group(c, tx, &program, group, op, writable)?;
        pass.set_bind_group(group as u32, &bound, &offsets);
    }
    if op.vertices.len() != program.vertex.len() {
        return refuse(REASON_INVALID, "an op binds every declared vertex buffer");
    }
    for (position, (slot, id, offset, size)) in op.vertices.iter().enumerate() {
        let (buffer, usage) = buffer_res(c, tx, *id)?;
        if usage & BUF_VERTEX == 0 {
            return refuse(REASON_UNSUPPORTED, "a vertex buffer requires vertex usage");
        }
        if usize::from(*slot) != position {
            return refuse(
                REASON_INVALID,
                "vertex buffer slots follow the program's declaration order",
            );
        }
        let end = slice_end(*offset, *size, buffer.size())?;
        pass.set_vertex_buffer(u32::from(*slot), buffer.slice(*offset..end));
    }
    if let Some((id, offset, size)) = &op.index {
        let (buffer, usage) = buffer_res(c, tx, *id)?;
        if usage & BUF_INDEX == 0 {
            return refuse(REASON_UNSUPPORTED, "an index buffer requires index usage");
        }
        let end = slice_end(*offset, *size, buffer.size())?;
        let format = if op.index_format == 2 {
            wgpu::IndexFormat::Uint16
        } else {
            wgpu::IndexFormat::Uint32
        };
        pass.set_index_buffer(buffer.slice(*offset..end), format);
    }
    let vertices = op
        .first
        .checked_add(op.count)
        .ok_or_else(|| Refusal::new(REFUSED, REASON_INVALID, "draw range overflow"))?;
    let instances = op
        .first_instance
        .checked_add(op.instances)
        .ok_or_else(|| Refusal::new(REFUSED, REASON_INVALID, "instance range overflow"))?;
    if op.indexed() {
        pass.draw_indexed(
            op.first..vertices,
            op.base_vertex,
            op.first_instance..instances,
        );
    } else {
        pass.draw(op.first..vertices, op.first_instance..instances);
    }
    Ok(())
}

/// A 4-byte aligned `[offset, offset + size)` range inside a buffer. Size zero means
/// "to the end".
fn slice_end(offset: u64, size: u32, length: u64) -> VResult<u64> {
    let end = if size == 0 {
        length
    } else {
        offset
            .checked_add(u64::from(size))
            .ok_or_else(|| Refusal::new(REFUSED, REASON_INVALID, "range overflow"))?
    };
    if !offset.is_multiple_of(4)
        || (size != 0 && !end.is_multiple_of(4))
        || offset >= length
        || end > length
    {
        return refuse(
            REASON_INVALID,
            "buffer slice is unaligned or outside the buffer",
        );
    }
    Ok(end)
}

fn stages(bits: u8) -> VResult<wgpu::ShaderStages> {
    use wgpu::ShaderStages as S;
    Ok(match bits {
        1 => S::VERTEX,
        2 => S::FRAGMENT,
        3 => S::VERTEX_FRAGMENT,
        4 => S::COMPUTE,
        5 => S::VERTEX | S::COMPUTE,
        6 => S::FRAGMENT | S::COMPUTE,
        7 => S::VERTEX | S::FRAGMENT | S::COMPUTE,
        _ => return malformed("bad-enum", "visibility"),
    })
}

fn binding_type(decl: &BindingDecl) -> VResult<wgpu::BindingType> {
    let buffer = |read_only| wgpu::BindingType::Buffer {
        ty: if decl.kind == 1 {
            wgpu::BufferBindingType::Uniform
        } else {
            wgpu::BufferBindingType::Storage { read_only }
        },
        has_dynamic_offset: decl.dynamic,
        min_binding_size: None,
    };
    let texture = |sample_type| wgpu::BindingType::Texture {
        sample_type,
        view_dimension: wgpu::TextureViewDimension::D2,
        multisampled: false,
    };
    let sampler = |kind| wgpu::BindingType::Sampler(kind);
    Ok(match (decl.kind, decl.sample) {
        (1, _) | (2, _) => buffer(false),
        (3, _) => buffer(true),
        (4, 0) => texture(wgpu::TextureSampleType::Float { filterable: true }),
        (4, 1) => texture(wgpu::TextureSampleType::Float { filterable: false }),
        (4, 2) => texture(wgpu::TextureSampleType::Depth),
        (4, 4) => texture(wgpu::TextureSampleType::Uint),
        (5, 1) => sampler(wgpu::SamplerBindingType::Filtering),
        (5, 2) => sampler(wgpu::SamplerBindingType::NonFiltering),
        (5, 3) => sampler(wgpu::SamplerBindingType::Comparison),
        _ => return malformed("bad-enum", "sample type for this binding kind"),
    })
}

fn is_integer(format: wgpu::TextureFormat) -> bool {
    matches!(
        format,
        wgpu::TextureFormat::R16Uint | wgpu::TextureFormat::R32Uint
    )
}

/// An object an op's bind group entry will borrow.
enum Prepared {
    Buffer(wgpu::Buffer, u64, Option<wgpu::BufferSize>),
    View(wgpu::TextureView),
    Sampler(wgpu::Sampler),
}

/// One bind group per declared group of the op. Dynamic offsets follow binding order.
fn bind_group(
    c: &Context,
    tx: &Transaction,
    program: &ProgramObjects,
    group: usize,
    op: &Op,
    writable: &[(u64, u32, bool)],
) -> VResult<(wgpu::BindGroup, Vec<u32>)> {
    let rows: Vec<&BindRow> = op
        .binds
        .iter()
        .filter(|row| usize::from(row.group) == group)
        .collect();
    let mut decls: Vec<&BindingDecl> = program
        .decls
        .iter()
        .filter(|decl| usize::from(decl.group) == group)
        .collect();
    if rows.len() != decls.len() {
        return refuse(
            REASON_INVALID,
            "an op binds exactly the bindings its program declares",
        );
    }
    decls.sort_by_key(|decl| decl.binding);
    // A filtering sampler needs every float texture of the group filterable.
    if rows
        .iter()
        .any(|row| matches!(row.bind, Bind::Sampler { kind: 1, .. }))
    {
        for row in &rows {
            if let Bind::Texture { id, .. } = row.bind {
                let info = texture_res(c, tx, id)?;
                let filterable = info
                    .format
                    .guaranteed_format_features(c.features)
                    .flags
                    .contains(wgpu::TextureFormatFeatureFlags::FILTERABLE);
                if !info.format.has_depth_aspect() && !is_integer(info.format) && !filterable {
                    return refuse(
                        REASON_UNSUPPORTED,
                        "sampled format is not filterable on enabled device; missing FLOAT32_FILTERABLE",
                    );
                }
            }
        }
    }
    // Pass one owns every object; pass two borrows them into the entries.
    let mut prepared = Vec::with_capacity(decls.len());
    let mut offsets = Vec::new();
    for decl in &decls {
        let Some(row) = rows.iter().find(|row| row.binding == decl.binding) else {
            return refuse(
                REASON_INVALID,
                format!("op does not bind [{} {}]", decl.group, decl.binding),
            );
        };
        prepared.push(prepare_bind(
            c,
            tx,
            decl,
            &row.bind,
            writable,
            &mut offsets,
        )?);
    }
    let entries: Vec<wgpu::BindGroupEntry> = decls
        .iter()
        .zip(&prepared)
        .map(|(decl, prepared)| wgpu::BindGroupEntry {
            binding: u32::from(decl.binding),
            resource: match prepared {
                Prepared::Buffer(buffer, offset, size) => {
                    wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                        buffer,
                        offset: *offset,
                        size: *size,
                    })
                }
                Prepared::View(view) => wgpu::BindingResource::TextureView(view),
                Prepared::Sampler(sampler) => wgpu::BindingResource::Sampler(sampler),
            },
        })
        .collect();
    let bound = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: None,
        layout: &program.groups[group],
        entries: &entries,
    });
    Ok((bound, offsets))
}

fn prepare_bind(
    c: &Context,
    tx: &Transaction,
    decl: &BindingDecl,
    bind: &Bind,
    writable: &[(u64, u32, bool)],
    offsets: &mut Vec<u32>,
) -> VResult<Prepared> {
    Ok(match (decl.kind, bind) {
        (
            1..=3,
            Bind::Buffer {
                id,
                offset,
                dynamic,
                size,
            },
        ) => {
            let (buffer, usage) = buffer_res(c, tx, *id)?;
            let needed = if decl.kind == 1 {
                BUF_UNIFORM
            } else {
                BUF_STORAGE
            };
            if usage & needed == 0 {
                return refuse(
                    REASON_UNSUPPORTED,
                    "buffer binding needs the uniform or storage usage its program declares",
                );
            }
            let alignment = u64::from(if decl.kind == 1 {
                c.limits.uniform
            } else {
                c.limits.storage
            });
            if !offset.is_multiple_of(alignment) {
                return refuse(REASON_INVALID, "buffer binding offset is misaligned");
            }
            let dynamic_offset = *dynamic;
            let dynamic = u64::from(dynamic_offset);
            if decl.dynamic {
                if !dynamic.is_multiple_of(alignment) {
                    return refuse(
                        REASON_VALIDATION,
                        format!("misaligned dynamic offset: the device asks for a multiple of {alignment}"),
                    );
                }
                offsets.push(dynamic_offset);
            } else if dynamic != 0 {
                return refuse(
                    REASON_INVALID,
                    "dynamic offset on a binding declared without one",
                );
            }
            let length = if *size == 0 {
                buffer.size()
            } else {
                offset
                    .checked_add(dynamic)
                    .and_then(|start| start.checked_add(u64::from(*size)))
                    .ok_or_else(|| {
                        Refusal::new(REFUSED, REASON_INVALID, "binding range overflow")
                    })?
            };
            if length > buffer.size() {
                return refuse(REASON_VALIDATION, "buffer binding lies outside the buffer");
            }
            Prepared::Buffer(buffer, *offset, wgpu::BufferSize::new(u64::from(*size)))
        }
        (
            4,
            Bind::Texture {
                id,
                mip,
                mips,
                aspect: view_aspect,
            },
        ) => {
            let info = texture_res(c, tx, *id)?;
            if info.usage & TEX_SAMPLED == 0 {
                return refuse(
                    REASON_UNSUPPORTED,
                    "a sampled texture requires sampled usage",
                );
            }
            if info.samples != 1 {
                return refuse(
                    REASON_UNSUPPORTED,
                    "a multisampled texture cannot be sampled directly",
                );
            }
            let end = u32::from(*mip) + u32::from(*mips);
            if *mips == 0 || end > info.mips {
                return refuse(
                    REASON_INVALID,
                    "texture binding mip range is outside the texture",
                );
            }
            let float = !info.format.has_depth_aspect() && !is_integer(info.format);
            let matches = match decl.sample {
                0 | 1 => float,
                2 => info.format.has_depth_aspect(),
                4 => is_integer(info.format),
                _ => false,
            };
            if !matches {
                return refuse(
                    REASON_VALIDATION,
                    "sampled texture format differs from the declared sample type",
                );
            }
            let overlaps = writable.iter().any(|(resource, write_mip, depth)| {
                *resource == *id
                    && u32::from(*mip) <= *write_mip
                    && *write_mip < end
                    && (*view_aspect == 0 || *depth)
            });
            if overlaps {
                return refuse(
                    REASON_VALIDATION,
                    "overlapping sampled and writable texture subresource",
                );
            }
            Prepared::View(info.texture.create_view(&wgpu::TextureViewDescriptor {
                label: None,
                format: None,
                usage: None,
                base_mip_level: u32::from(*mip),
                mip_level_count: Some(u32::from(*mips)),
                base_array_layer: 0,
                array_layer_count: Some(1),
                dimension: Some(wgpu::TextureViewDimension::D2),
                aspect: aspect(*view_aspect)?,
            }))
        }
        (
            5,
            Bind::Sampler {
                mag,
                min,
                mip,
                address: addressing,
                kind,
            },
        ) => {
            let filtering = *kind == 1;
            let taps = |code: u8| {
                if filtering {
                    filter(code)
                } else {
                    Ok(wgpu::FilterMode::Nearest)
                }
            };
            let mipmap = if filtering && *mip == 1 {
                wgpu::MipmapFilterMode::Linear
            } else {
                wgpu::MipmapFilterMode::Nearest
            };
            Prepared::Sampler(c.device.create_sampler(&wgpu::SamplerDescriptor {
                label: None,
                mag_filter: taps(*mag)?,
                min_filter: taps(*min)?,
                mipmap_filter: mipmap,
                address_mode_u: address(*addressing)?,
                address_mode_v: address(*addressing)?,
                address_mode_w: address(*addressing)?,
                ..Default::default()
            }))
        }
        _ => {
            return refuse(
                REASON_INVALID,
                "bind kind differs from the program's declaration",
            );
        }
    })
}

/// Interns a pipeline on first use from the program and the op's complete draw state.
fn build_pipeline(
    c: &Context,
    key: &PipelineKey,
    op: &Op,
    program: &ProgramObjects,
) -> VResult<wgpu::RenderPipeline> {
    let attributes: Vec<Vec<wgpu::VertexAttribute>> = program
        .vertex
        .iter()
        .map(|vertex| {
            vertex
                .attrs
                .iter()
                .map(|(location, offset, format)| {
                    Ok(wgpu::VertexAttribute {
                        format: vertex_format(*format)?,
                        offset: u64::from(*offset),
                        shader_location: u32::from(*location),
                    })
                })
                .collect::<VResult<_>>()
        })
        .collect::<VResult<_>>()?;
    let buffers: Vec<wgpu::VertexBufferLayout> = program
        .vertex
        .iter()
        .zip(&attributes)
        .map(|(vertex, attributes)| wgpu::VertexBufferLayout {
            array_stride: u64::from(vertex.stride),
            step_mode: if vertex.step == 2 {
                wgpu::VertexStepMode::Instance
            } else {
                wgpu::VertexStepMode::Vertex
            },
            attributes,
        })
        .collect();
    let layouts: Vec<Option<&wgpu::BindGroupLayout>> = program.groups.iter().map(Some).collect();
    let layout = c
        .device
        .create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: None,
            bind_group_layouts: &layouts,
            immediate_size: 0,
        });
    let color = match key.color {
        Some(code) => Some((format_of(code)?, blend_state(key.blend)?)),
        None => None,
    };
    let targets = [color.map(|(format, blend)| wgpu::ColorTargetState {
        format,
        blend,
        write_mask: wgpu::ColorWrites::ALL,
    })];
    let depth_stencil = match key.depth {
        Some(code) => Some(wgpu::DepthStencilState {
            format: format_of(code)?,
            depth_write_enabled: Some(key.write != 0),
            depth_compare: Some(compare_function(key.compare)?),
            stencil: wgpu::StencilState::default(),
            bias: Default::default(),
        }),
        None => None,
    };
    Ok(c.device
        .create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: None,
            layout: Some(&layout),
            vertex: wgpu::VertexState {
                module: &program.module,
                entry_point: Some(op.vs.as_str()),
                compilation_options: Default::default(),
                buffers: &buffers,
            },
            primitive: Default::default(),
            depth_stencil,
            multisample: wgpu::MultisampleState {
                count: key.samples.max(1),
                ..Default::default()
            },
            fragment: if op.fs.is_empty() {
                None
            } else {
                Some(wgpu::FragmentState {
                    module: &program.module,
                    entry_point: Some(op.fs.as_str()),
                    compilation_options: Default::default(),
                    targets: &targets,
                })
            },
            multiview_mask: None,
            cache: None,
        }))
}

fn blend_state(mode: u8) -> VResult<Option<wgpu::BlendState>> {
    Ok(match mode {
        0 => None,
        1 => Some(wgpu::BlendState::ALPHA_BLENDING),
        2 => Some(wgpu::BlendState::PREMULTIPLIED_ALPHA_BLENDING),
        _ => return malformed("bad-enum", "blend mode"),
    })
}

fn load_color(code: u8, clear: [f32; 4]) -> VResult<wgpu::LoadOp<wgpu::Color>> {
    Ok(match code {
        0 => wgpu::LoadOp::Load,
        1 => wgpu::LoadOp::Clear(wgpu::Color {
            r: f64::from(clear[0]),
            g: f64::from(clear[1]),
            b: f64::from(clear[2]),
            a: f64::from(clear[3]),
        }),
        _ => return malformed("bad-enum", "load op"),
    })
}

fn load_depth(code: u8, clear: f32) -> VResult<wgpu::LoadOp<f32>> {
    Ok(match code {
        0 => wgpu::LoadOp::Load,
        1 => wgpu::LoadOp::Clear(clear),
        _ => return malformed("bad-enum", "load op"),
    })
}

fn store_op(code: u8) -> VResult<wgpu::StoreOp> {
    Ok(match code {
        1 => wgpu::StoreOp::Store,
        2 => wgpu::StoreOp::Discard,
        _ => return malformed("bad-enum", "store op"),
    })
}

fn aspect(code: u8) -> VResult<wgpu::TextureAspect> {
    Ok(match code {
        0 => wgpu::TextureAspect::All,
        1 => wgpu::TextureAspect::DepthOnly,
        2 => wgpu::TextureAspect::StencilOnly,
        _ => return malformed("bad-enum", "aspect"),
    })
}

fn filter(code: u8) -> VResult<wgpu::FilterMode> {
    Ok(match code {
        0 => wgpu::FilterMode::Nearest,
        1 => wgpu::FilterMode::Linear,
        _ => return malformed("bad-enum", "filter"),
    })
}

fn address(code: u8) -> VResult<wgpu::AddressMode> {
    Ok(match code {
        0 => wgpu::AddressMode::ClampToEdge,
        1 => wgpu::AddressMode::Repeat,
        2 => wgpu::AddressMode::MirrorRepeat,
        _ => return malformed("bad-enum", "address mode"),
    })
}

/// Bytes per texel of a CPU-readable aspect, or `None` when the aspect is opaque.
fn readable_texel(format: wgpu::TextureFormat, aspect: wgpu::TextureAspect) -> Option<u32> {
    match format {
        // depth24plus has no mandated memory representation. wgpu-core never lets its
        // depth aspect be a copy source (`validate_texture_copy_src_format`).
        wgpu::TextureFormat::Depth24Plus | wgpu::TextureFormat::Depth24PlusStencil8 => None,
        _ => format.block_copy_size(Some(aspect)),
    }
}

/// Stages a copy into a MAP_READ buffer. The copy rides the batch's one submission;
/// mapping starts only after that submission is known accepted.
fn apply_readback(
    c: &mut Context,
    tx: &mut Transaction,
    request: u64,
    r: &Readback,
) -> VResult<()> {
    let pending = if !r.buffer {
        let info = if r.surface {
            let state = slot(c, tx, r.slot).ok_or_else(|| {
                Refusal::new(
                    REFUSED,
                    REASON_INVALID,
                    "no surface is attached to this slot",
                )
            })?;
            let texture = state
                .target
                .clone()
                .ok_or_else(|| Refusal::new(REFUSED, REASON_STALE, "surface slot is detached"))?;
            let format = format_of(state.format)?;
            TexInfo {
                width: texture.width(),
                height: texture.height(),
                texture,
                code: state.format,
                format,
                usage: TEX_COPY_SRC,
                mips: 1,
                samples: 1,
            }
        } else {
            texture_res(c, tx, r.id)?
        };
        if info.samples != 1 {
            return refuse(
                REASON_UNSUPPORTED,
                "a readback needs a single-sample source",
            );
        }
        let aspect = aspect(r.aspect)?;
        // The format check comes first: it is the capability the caller is missing.
        let texel = match readable_texel(info.format, aspect) {
            Some(texel) => texel,
            // Probe hook: record the copy anyway; wgpu validates it inside the batch's scope.
            None if RAW_DEPTH_COPY.load(std::sync::atomic::Ordering::Relaxed) => 4,
            None => {
                return refuse(
                    REASON_UNSUPPORTED,
                    "the depth aspect of depth24plus is not CPU-readable; target depth32float or blit to r32uint",
                );
            }
        };
        if info.usage & TEX_COPY_SRC == 0 {
            return refuse(
                REASON_UNSUPPORTED,
                "a readback source requires copy-src usage",
            );
        }
        if r.format != info.code {
            return refuse(
                REASON_INVALID,
                "readback format differs from the source texel",
            );
        }
        let [x, y, w, h] = r.rect;
        if u32::from(r.mip) >= info.mips {
            return refuse(REASON_INVALID, "readback mip is outside the texture");
        }
        let (width, height) = info.mip_extent(r.mip);
        if w == 0
            || h == 0
            || x.checked_add(w).is_none_or(|end| end > width)
            || y.checked_add(h).is_none_or(|end| end > height)
        {
            return refuse(
                REASON_INVALID,
                "readback rectangle is outside the subresource",
            );
        }
        let row_bytes = u64::from(w) * u64::from(texel);
        let stride = row_bytes.div_ceil(256) * 256;
        let bytes = stride * u64::from(h);
        let buffer = c.device.create_buffer(&wgpu::BufferDescriptor {
            label: None,
            size: bytes,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        tx.encoder().copy_texture_to_buffer(
            wgpu::TexelCopyTextureInfo {
                texture: &info.texture,
                mip_level: u32::from(r.mip),
                origin: wgpu::Origin3d { x, y, z: 0 },
                aspect,
            },
            wgpu::TexelCopyBufferInfo {
                buffer: &buffer,
                layout: wgpu::TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(stride as u32),
                    rows_per_image: Some(h),
                },
            },
            wgpu::Extent3d {
                width: w,
                height: h,
                depth_or_array_layers: 1,
            },
        );
        PendingReadback {
            request,
            buffer,
            bytes,
            stride: stride as u32,
            row_bytes: row_bytes as u32,
            rows: h,
            format: info.code,
            width: w,
            height: h,
            offset: 0,
        }
    } else {
        let (source, usage) = buffer_res(c, tx, r.id)?;
        if usage & BUF_COPY_SRC == 0 {
            return refuse(
                REASON_UNSUPPORTED,
                "a readback source requires copy-src usage",
            );
        }
        if !r.offset.is_multiple_of(4) || r.size == 0 || !r.size.is_multiple_of(4) {
            return refuse(
                REASON_INVALID,
                "a buffer readback offset and size must be multiples of 4",
            );
        }
        if r.offset
            .checked_add(u64::from(r.size))
            .is_none_or(|end| end > source.size())
        {
            return refuse(REASON_INVALID, "buffer readback lies outside the buffer");
        }
        let bytes = u64::from(r.size);
        let buffer = c.device.create_buffer(&wgpu::BufferDescriptor {
            label: None,
            size: bytes,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        tx.encoder()
            .copy_buffer_to_buffer(&source, r.offset, &buffer, 0, bytes);
        PendingReadback {
            request,
            buffer,
            bytes,
            stride: r.size,
            row_bytes: r.size,
            rows: 1,
            format: 0,
            width: r.size,
            height: 1,
            offset: r.offset,
        }
    };
    // One delivery has to fit the fact budget whole: a readback fact is never dropped.
    if pending.bytes + FACT_HEADER as u64 > MAX_PENDING_BYTES as u64 {
        return refuse(
            REASON_CAPACITY,
            "readback exceeds the pending-fact budget of one delivery",
        );
    }
    if c.staging + pending.bytes > MAX_STAGING_BYTES {
        return refuse(
            REASON_CAPACITY,
            "readback staging exceeds its budget until delivery settles",
        );
    }
    tx.readbacks.push(pending);
    tx.has_work = true;
    tx.requests.push(request);
    Ok(())
}
