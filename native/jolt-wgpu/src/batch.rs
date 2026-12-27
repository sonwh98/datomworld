//! Native batch execution and the §6.1 C ABI.
#![allow(clippy::too_many_arguments)]
use super::*;
use std::collections::VecDeque;

pub(crate) mod decode;
#[path = "replay.rs"]
mod execute;
pub(crate) mod ffi;
#[cfg(test)]
mod ffi_tests;
mod flat;

use super::events::{BatchInbox, DeviceSignals};
use decode::Command;
use execute::{Mapping, PipelineKey, Resource, Slot};

pub const ABI_VERSION: u32 = 1;
pub const OPEN_DESCRIPTOR: usize = 24;
pub const SURFACE_DESCRIPTOR: usize = 8;
pub const ERROR_CAP: usize = 4096;
pub const DETAIL_CAP: usize = 1024;
pub const MAX_BATCH_BYTES: usize = 128 << 20;
pub const MAX_COMMANDS: u32 = 4096;
pub const MAX_BLOB_BYTES: usize = 32 << 20;
pub const MAX_PENDING_BYTES: usize = 16 << 20;
pub const STALL_PENDING_BYTES: usize = 8 << 20;
pub const MAX_STAGING_BYTES: u64 = 64 << 20;
pub const FACT_HEADER: usize = 20;
const CLOSE_SETTLE: std::time::Duration = std::time::Duration::from_secs(2);
#[cfg(feature = "test-readback")]
const MAGIC: [u8; 4] = *b"DWG0";

pub const OK: i64 = 0;
pub const INVALID_ARGUMENT: i64 = -1;
pub const INVALID_CONTEXT: i64 = -2;
pub const CLOSED: i64 = -3;
pub const BAD_VERSION: i64 = -4;
pub const REFUSED: i64 = -5;
pub const CAPACITY: i64 = -6;
pub const UNAVAILABLE: i64 = -7;
pub const ACCEPTANCE_UNKNOWN: i64 = -8;
pub const LOST: i64 = -9;
pub const BUSY: i64 = -10;
pub const OUTDATED: i64 = -11;
pub const UNSUPPORTED: i64 = -12;
pub const LIMIT: i64 = -13;
pub const PANIC: i64 = -99;

pub const REASON_INVALID: u8 = 1;
pub const REASON_UNSUPPORTED: u8 = 2;
pub const REASON_STALE: u8 = 3;
pub const REASON_CAPACITY: u8 = 4;
pub const REASON_LOST: u8 = 7;
pub const REASON_VALIDATION: u8 = 8;
pub const REASON_INTERNAL: u8 = 10;

pub const FACT_READY: u16 = 1;
pub const FACT_SUBMITTED: u16 = 3;
pub const FACT_ACCEPTANCE_UNKNOWN: u16 = 4;
pub const FACT_PRESENTED: u16 = 6;
pub const FACT_COMPLETED: u16 = 7;
pub const FACT_READBACK_READY: u16 = 8;
pub const FACT_READBACK_FAILED: u16 = 9;
pub const FACT_REFUSED: u16 = 10;
pub const FACT_DIAGNOSTIC: u16 = 12;
pub const FACT_LOST: u16 = 13;
pub const FACT_CLOSED: u16 = 14;

const RESULT_OK: u8 = 1;
const RESULT_FAILED: u8 = 3;
const MILESTONE_NONE: u8 = 0;

// Usage bits of the model's tables.
pub const BUF_COPY_SRC: u32 = 1;
pub const BUF_COPY_DST: u32 = 2;
pub const BUF_INDEX: u32 = 4;
pub const BUF_VERTEX: u32 = 8;
pub const BUF_UNIFORM: u32 = 16;
pub const BUF_STORAGE: u32 = 32;
pub const TEX_COPY_SRC: u32 = 1;
pub const TEX_COPY_DST: u32 = 2;
pub const TEX_SAMPLED: u32 = 4;
pub const TEX_RENDER: u32 = 16;
// `ready` format-row flags.
pub const CAP_RENDER: u8 = 1;
pub const CAP_BLEND: u8 = 2;
pub const CAP_FILTER: u8 = 4;
pub const CAP_COPY: u8 = 8;
pub const CAP_MSAA4: u8 = 16;
// `ready` external-media capability bits.
pub const EXT_EXTERNAL_TEXTURE: u8 = 1;
pub const EXT_NV12_FEATURE: u8 = 2;
pub const EXT_P010_FEATURE: u8 = 4;
pub const EXT_NV12_SAMPLED: u8 = 8;
pub const EXT_P010_SAMPLED: u8 = 16;

// ---------------------------------------------------------------------------
// Diagnostic, refusal and boundary
// ---------------------------------------------------------------------------
thread_local! {
    static LAST_ERROR: std::cell::RefCell<String> = const { std::cell::RefCell::new(String::new()) };
}

fn bound(text: &str, cap: usize) -> String {
    if text.len() <= cap {
        return text.to_owned();
    }
    let mut end = cap;
    while !text.is_char_boundary(end) {
        end -= 1;
    }
    text[..end].to_owned()
}

fn set_error(text: impl AsRef<str>) {
    let text = bound(text.as_ref(), ERROR_CAP);
    LAST_ERROR.with_borrow_mut(|saved| *saved = text);
}

pub fn error_text() -> String {
    LAST_ERROR.with_borrow(|saved| saved.clone())
}

pub fn abi_version() -> u32 {
    ABI_VERSION
}

/// Returns the saved diagnostic's byte length. `cap == 0` only measures. Otherwise at most
/// `cap - 1` bytes and a NUL terminator are copied. A null buffer with a positive capacity
/// reports `INVALID_ARGUMENT` and preserves the diagnostic.
pub unsafe fn last_error(buf: *mut u8, cap: usize) -> i64 {
    let text = error_text();
    if cap == 0 {
        return text.len() as i64;
    }
    if range(buf as usize, cap).is_err() {
        return INVALID_ARGUMENT;
    }
    let n = text.len().min(cap - 1);
    unsafe {
        std::ptr::copy_nonoverlapping(text.as_ptr(), buf, n);
        *buf.add(n) = 0;
    }
    text.len() as i64
}

/// A definite rejection: `rc` is the status and `reason` the fact's reason code.
#[derive(Debug)]
pub(crate) struct Refusal {
    pub rc: i64,
    pub reason: u8,
    pub detail: String,
}

pub(crate) type VResult<T> = std::result::Result<T, Refusal>;

impl Refusal {
    fn new(rc: i64, reason: u8, detail: impl Into<String>) -> Self {
        Self {
            rc,
            reason,
            detail: bound(&detail.into(), DETAIL_CAP),
        }
    }
}

fn refuse<T>(reason: u8, detail: impl Into<String>) -> VResult<T> {
    Err(Refusal::new(REFUSED, reason, detail))
}

fn malformed<T>(class: &str, detail: impl Into<String>) -> VResult<T> {
    let detail = detail.into();
    refuse(REASON_INVALID, format!("{class}: {detail}"))
}

/// No entry unwinds: a panic becomes `PANIC` plus a bounded diagnostic.
fn guard(f: impl FnOnce() -> Result<i64>) -> i64 {
    // Error scopes and polling are device-wide. A backend may share a device
    // across several logical contexts, so serialize ABI calls across that pool.
    static EXECUTION: Mutex<()> = Mutex::new(());
    match catch_unwind(AssertUnwindSafe(|| {
        let _execution = lock(&EXECUTION);
        f()
    })) {
        Ok(Ok(status)) => status,
        Ok(Err((code, message))) => {
            set_error(message);
            code
        }
        Err(panic) => {
            let detail = panic
                .downcast_ref::<&str>()
                .map(|s| s.to_string())
                .or_else(|| panic.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "Rust panic".into());
            set_error(format!("Rust panic: {detail}"));
            PANIC
        }
    }
}

fn pair_bytes(value: u64) -> Vec<u8> {
    let [lo, hi] = [value as u32, (value >> 32) as u32];
    let mut bytes = lo.to_le_bytes().to_vec();
    bytes.extend(hi.to_le_bytes());
    bytes
}

// ---------------------------------------------------------------------------
// Formats and closed enum tables
// ---------------------------------------------------------------------------
const FORMATS: [(u8, wgpu::TextureFormat); 16] = [
    (1, wgpu::TextureFormat::Rgba8Unorm),
    (2, wgpu::TextureFormat::Bgra8Unorm),
    (3, wgpu::TextureFormat::Rgba16Float),
    (4, wgpu::TextureFormat::Rgba32Float),
    (5, wgpu::TextureFormat::Depth24Plus),
    (6, wgpu::TextureFormat::Depth24PlusStencil8),
    (7, wgpu::TextureFormat::R8Unorm),
    (8, wgpu::TextureFormat::Rg8Unorm),
    (9, wgpu::TextureFormat::R16Uint),
    (10, wgpu::TextureFormat::R32Uint),
    (11, wgpu::TextureFormat::Depth32Float),
    (12, wgpu::TextureFormat::R32Float),
    (13, wgpu::TextureFormat::Rgba8UnormSrgb),
    (14, wgpu::TextureFormat::Bgra8UnormSrgb),
    (15, wgpu::TextureFormat::Bc1RgbaUnorm),
    (16, wgpu::TextureFormat::Bc3RgbaUnorm),
];

fn format_of(code: u8) -> VResult<wgpu::TextureFormat> {
    FORMATS
        .iter()
        .find(|(candidate, _)| *candidate == code)
        .map(|(_, format)| *format)
        .ok_or_else(|| Refusal::new(REFUSED, REASON_INVALID, "bad-enum: format"))
}

fn format_flags(format: wgpu::TextureFormat, features: wgpu::Features) -> u8 {
    use wgpu::TextureFormatFeatureFlags as F;
    use wgpu::TextureUsages as U;
    let allowed = format.guaranteed_format_features(features);
    let mut flags = 0;
    if allowed.allowed_usages.contains(U::RENDER_ATTACHMENT) {
        flags |= CAP_RENDER;
    }
    if allowed.flags.contains(F::BLENDABLE) {
        flags |= CAP_BLEND;
    }
    if allowed.flags.contains(F::FILTERABLE) {
        flags |= CAP_FILTER;
    }
    if allowed.allowed_usages.contains(U::COPY_SRC) {
        flags |= CAP_COPY;
    }
    if allowed.flags.contains(F::MULTISAMPLE_X4) {
        flags |= CAP_MSAA4;
    }
    flags
}

fn buffer_usage(bits: u32) -> VResult<wgpu::BufferUsages> {
    use wgpu::BufferUsages as B;
    const TABLE: [(u32, wgpu::BufferUsages); 7] = [
        (BUF_COPY_SRC, B::COPY_SRC),
        (BUF_COPY_DST, B::COPY_DST),
        (BUF_INDEX, B::INDEX),
        (BUF_VERTEX, B::VERTEX),
        (BUF_UNIFORM, B::UNIFORM),
        (BUF_STORAGE, B::STORAGE),
        (64, B::MAP_READ),
    ];
    let mut usage = wgpu::BufferUsages::empty();
    for (bit, value) in TABLE {
        if bits & bit != 0 {
            usage |= value;
        }
    }
    if bits & !127 != 0 || usage.is_empty() {
        return malformed("bad-enum", "buffer usage");
    }
    Ok(usage)
}

fn texture_usage(bits: u32) -> VResult<wgpu::TextureUsages> {
    use wgpu::TextureUsages as T;
    const TABLE: [(u32, wgpu::TextureUsages); 5] = [
        (TEX_COPY_SRC, T::COPY_SRC),
        (TEX_COPY_DST, T::COPY_DST),
        (TEX_SAMPLED, T::TEXTURE_BINDING),
        (8, T::STORAGE_BINDING),
        (TEX_RENDER, T::RENDER_ATTACHMENT),
    ];
    let mut usage = wgpu::TextureUsages::empty();
    for (bit, value) in TABLE {
        if bits & bit != 0 {
            usage |= value;
        }
    }
    if bits & !31 != 0 || usage.is_empty() {
        return malformed("bad-enum", "texture usage");
    }
    Ok(usage)
}

fn vertex_format(code: u8) -> VResult<wgpu::VertexFormat> {
    Ok(match code {
        1 => wgpu::VertexFormat::Float32,
        2 => wgpu::VertexFormat::Float32x2,
        3 => wgpu::VertexFormat::Float32x3,
        4 => wgpu::VertexFormat::Float32x4,
        5 => wgpu::VertexFormat::Uint32,
        6 => wgpu::VertexFormat::Uint32x2,
        7 => wgpu::VertexFormat::Uint32x4,
        8 => wgpu::VertexFormat::Unorm8x4,
        9 => wgpu::VertexFormat::Uint16x4,
        10 => wgpu::VertexFormat::Sint32,
        _ => return malformed("bad-enum", "vertex format"),
    })
}

fn compare_function(code: u8) -> VResult<wgpu::CompareFunction> {
    Ok(match code {
        0 => wgpu::CompareFunction::Always,
        1 => wgpu::CompareFunction::Less,
        2 => wgpu::CompareFunction::LessEqual,
        3 => wgpu::CompareFunction::Greater,
        4 => wgpu::CompareFunction::GreaterEqual,
        5 => wgpu::CompareFunction::Equal,
        6 => wgpu::CompareFunction::NotEqual,
        7 => wgpu::CompareFunction::Never,
        _ => return malformed("bad-enum", "compare"),
    })
}

// ---------------------------------------------------------------------------
// Facts
// ---------------------------------------------------------------------------
/// Probe hook. When set, a readback of an opaque depth aspect is recorded and handed to
/// wgpu instead of being refused up front, so a probe can show the backend's own refusal.
pub static RAW_DEPTH_COPY: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

pub(crate) struct Fact {
    pub kind: u16,
    pub request: u64,
    pub epoch: u32,
    pub payload: Vec<u8>,
}

impl Fact {
    pub fn new(kind: u16, request: u64, epoch: u32, payload: Vec<u8>) -> Self {
        Self {
            kind,
            request,
            epoch,
            payload,
        }
    }

    pub fn text(kind: u16, request: u64, epoch: u32, reason: u8, detail: &str) -> Self {
        let detail = bound(detail, DETAIL_CAP).into_bytes();
        let mut payload = vec![reason];
        payload.extend((detail.len() as u16).to_le_bytes());
        payload.extend(detail);
        Self::new(kind, request, epoch, payload)
    }

    pub fn len(&self) -> usize {
        FACT_HEADER + self.payload.len()
    }

    pub fn encode(&self, out: &mut Vec<u8>) {
        out.clear();
        out.extend(self.kind.to_le_bytes());
        out.extend(0u16.to_le_bytes());
        out.extend(pair_bytes(self.request));
        out.extend(self.epoch.to_le_bytes());
        out.extend((self.payload.len() as u32).to_le_bytes());
        out.extend_from_slice(&self.payload);
    }
}

/// Pending facts. Ordinary facts saturate at a byte ceiling. `completed` is a coalesced
/// watermark and `lost` has its own slot: neither can be evicted by diagnostics.
#[derive(Default)]
pub(crate) struct FactQueue {
    pub pending: VecDeque<Fact>,
    pub bytes: usize,
    completed: Option<(u64, u32)>,
    lost: Option<(u32, u32, String)>,
    lost_queued: bool,
    pub dropped: u64,
}

impl FactQueue {
    pub fn push(&mut self, fact: Fact) {
        let len = fact.len();
        if self.bytes + len <= MAX_PENDING_BYTES {
            self.bytes += len;
            self.pending.push_back(fact);
        } else {
            self.dropped += 1;
        }
    }

    /// Queues a fact that must not saturate.
    pub fn reserved(&mut self, fact: Fact) {
        self.bytes += fact.len();
        self.pending.push_back(fact);
    }

    /// Completion only advances.
    pub fn completed(&mut self, sequence: u64, epoch: u32) {
        if self
            .completed
            .is_none_or(|(previous, _)| sequence > previous)
        {
            self.completed = Some((sequence, epoch));
        }
    }

    /// Loss is latched once. Returns whether this call latched it.
    pub fn lost(&mut self, reason: u32, epoch: u32, detail: String) -> bool {
        if self.lost.is_some() {
            return false;
        }
        self.lost = Some((reason, epoch, bound(&detail, DETAIL_CAP)));
        true
    }

    pub fn lost_info(&self) -> Option<(u32, &str)> {
        self.lost
            .as_ref()
            .map(|(reason, _, detail)| (*reason, detail.as_str()))
    }

    /// Moves the non-saturable slots into the queue, in arrival order.
    fn settle(&mut self) {
        if let Some((sequence, epoch)) = self.completed.take() {
            self.reserved(Fact::new(FACT_COMPLETED, 0, epoch, pair_bytes(sequence)));
        }
        if self.lost.is_some() && !self.lost_queued {
            self.lost_queued = true;
            let (reason, epoch, detail) = self.lost.clone().expect("lost is set");
            let mut payload = reason.to_le_bytes().to_vec();
            payload.extend((detail.len() as u16).to_le_bytes());
            payload.extend(detail.as_bytes());
            self.reserved(Fact::new(FACT_LOST, 0, epoch, payload));
        }
    }

    /// True once every owed fact has been delivered.
    pub fn is_empty(&self) -> bool {
        self.pending.is_empty()
            && self.completed.is_none()
            && (self.lost.is_none() || self.lost_queued)
    }

    /// Copies whole records while they fit. `copy` receives each record's destination
    /// offset in the caller's buffer. Returns the bytes written and, when the next
    /// record does not fit, its required length. That record is not consumed.
    pub fn drain(
        &mut self,
        cap: usize,
        mut copy: impl FnMut(usize, &[u8]),
    ) -> (usize, Option<usize>) {
        let mut written = 0;
        let mut encoded = Vec::new();
        loop {
            self.settle();
            let Some(front) = self.pending.front() else {
                break;
            };
            let need = front.len();
            if written + need > cap {
                return (written, Some(need));
            }
            front.encode(&mut encoded);
            copy(written, &encoded);
            self.pending.pop_front();
            self.bytes -= need;
            written += need;
        }
        (written, None)
    }
}

// ---------------------------------------------------------------------------
// Context and registry
// ---------------------------------------------------------------------------
include!("context.rs");

fn ready_fact(
    epoch: u32,
    info: &wgpu::AdapterInfo,
    adapter: &wgpu::Adapter,
    features: wgpu::Features,
    limits: &wgpu::Limits,
) -> Fact {
    use wgpu::Backend;
    use wgpu::TextureUsages;
    let backend = match info.backend {
        Backend::Vulkan => 1,
        Backend::Metal => 2,
        Backend::Dx12 => 3,
        _ => 0,
    };
    let name = format!(
        "{} / {:?} / {} {}",
        info.name, info.backend, info.driver, info.driver_info
    );
    let mut payload = Vec::new();
    payload.extend(epoch.to_le_bytes());
    payload.push(backend);
    let name = bound(&name, DETAIL_CAP);
    payload.extend((name.len() as u16).to_le_bytes());
    payload.extend(name.as_bytes());
    let [word0, word1] = feature_words(features);
    payload.extend(word0.to_le_bytes());
    payload.extend(word1.to_le_bytes());
    payload.extend(limits.min_uniform_buffer_offset_alignment.to_le_bytes());
    payload.extend(limits.min_storage_buffer_offset_alignment.to_le_bytes());
    payload.extend(limits.max_texture_dimension_2d.to_le_bytes());
    payload.extend(pair_bytes(limits.max_buffer_size));
    payload.push(FORMATS.len() as u8);
    for (code, format) in FORMATS {
        payload.push(code);
        payload.push(format_flags(format, features));
    }
    let mut external = 0;
    if adapter
        .features()
        .contains(wgpu::Features::EXTERNAL_TEXTURE)
    {
        external |= EXT_EXTERNAL_TEXTURE;
    }
    for (feature, format, bits) in [
        (
            wgpu::Features::TEXTURE_FORMAT_NV12,
            wgpu::TextureFormat::NV12,
            EXT_NV12_FEATURE,
        ),
        (
            wgpu::Features::TEXTURE_FORMAT_P010,
            wgpu::TextureFormat::P010,
            EXT_P010_FEATURE,
        ),
    ] {
        if adapter.features().contains(feature) {
            external |= bits;
        }
        if adapter
            .get_texture_format_features(format)
            .allowed_usages
            .contains(TextureUsages::TEXTURE_BINDING)
        {
            external |= bits << 3;
        }
    }
    payload.push(external);
    for word in feature_words(adapter.features()) {
        payload.extend(word.to_le_bytes());
    }
    Fact::new(FACT_READY, 0, epoch, payload)
}

fn shared_device(registry: &mut Registry, features: wgpu::Features) -> Result<Arc<SharedDevice>> {
    let key = features.bits().0;
    if let Some(gpu) = registry.devices.get(&key) {
        if lock(&gpu.signals).lost.is_none() {
            return Ok(gpu.clone());
        }
    }
    // Reuse idle devices across reopen, while bounding the number of cached feature sets.
    if registry.devices.len() >= 8 {
        registry.devices.retain(|_, gpu| Arc::strong_count(gpu) > 1);
        if registry.devices.len() >= 8 && !registry.devices.contains_key(&key) {
            return fail(CAPACITY, "open: too many live feature sets");
        }
    }
    let instance = super::gpu_instance();
    let adapter =
        pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions::default()))
            .map_err(|e| (UNAVAILABLE, format!("open: no adapter: {e}")))?;
    let missing = features - adapter.features();
    if !missing.is_empty() {
        return fail(
            UNAVAILABLE,
            format!("open: unsupported features {missing:?}"),
        );
    }
    let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("jolt-wgpu batch device"),
        required_features: features,
        required_limits: adapter.limits(),
        ..Default::default()
    }))
    .map_err(|e| (UNAVAILABLE, format!("open: device request failed: {e}")))?;
    let signals = Arc::new(Mutex::new(DeviceSignals::default()));
    let errors = signals.clone();
    device.on_uncaptured_error(Arc::new(move |error| {
        lock(&errors).error(
            events::error_code(&error),
            bound(&error.to_string(), DETAIL_CAP),
        );
    }));
    let loss = signals.clone();
    device.set_device_lost_callback(move |reason, detail| {
        lock(&loss)
            .lost
            .get_or_insert_with(|| (reason as u32, bound(&detail, DETAIL_CAP)));
    });
    let gpu = Arc::new(SharedDevice {
        instance,
        adapter,
        device,
        queue,
        signals,
    });
    registry.devices.insert(key, gpu.clone());
    Ok(gpu)
}

fn open_context(features: wgpu::Features) -> Result<u64> {
    let mut registry = registry();
    if registry.contexts.len() + registry.retired.len() >= 64 {
        return fail(
            CAPACITY,
            "open: drain closed handles before opening more contexts",
        );
    }
    let gpu = shared_device(&mut registry, features)?;
    let limits = gpu.device.limits();
    let epoch = registry
        .epoch
        .checked_add(1)
        .ok_or_else(|| (UNAVAILABLE, "open: device epochs exhausted".into()))?;
    let id = registry
        .next
        .checked_add(1)
        .ok_or_else(|| (UNAVAILABLE, "open: context IDs exhausted".into()))?;
    let ready = ready_fact(
        epoch,
        &gpu.adapter.get_info(),
        &gpu.adapter,
        features,
        &limits,
    );
    let mut context = Context {
        epoch,
        device: gpu.device.clone(),
        queue: gpu.queue.clone(),
        gpu,
        windows: HashMap::new(),
        limits: execute::Limits {
            uniform: limits.min_uniform_buffer_offset_alignment,
            storage: limits.min_storage_buffer_offset_alignment,
            texture: limits.max_texture_dimension_2d,
            buffer: limits.max_buffer_size,
        },
        features,
        names: flat::Names::default(),
        resources: HashMap::new(),
        pipelines: HashMap::new(),
        slots: HashMap::new(),
        sequence: 0,
        facts: FactQueue::default(),
        inbox: Arc::new(Mutex::new(BatchInbox::default())),
        awaiting: Vec::new(),
        staging: 0,
        #[cfg(test)]
        panic_next_submit: false,
        #[cfg(test)]
        fail_next_present: false,
        #[cfg(test)]
        destroy_next_staging: false,
    };
    context.facts.reserved(ready);
    registry.epoch = epoch;
    registry.next = id;
    registry.contexts.insert(id, Arc::new(Mutex::new(context)));
    Ok(id)
}

fn range(ptr: usize, len: usize) -> Result<std::ops::Range<usize>> {
    if len != 0 && (ptr == 0 || len > isize::MAX as usize) {
        return fail(INVALID_ARGUMENT, "null pointer or length out of range");
    }
    let end = ptr
        .checked_add(len)
        .ok_or_else(|| (INVALID_ARGUMENT, "pointer range overflows".into()))?;
    Ok(ptr..end)
}

fn disjoint(input: usize, len: usize, output: usize, width: usize) -> Result<()> {
    let a = range(input, len)?;
    let b = range(output, width)?;
    if !a.is_empty() && a.start < b.end && b.start < a.end {
        return fail(INVALID_ARGUMENT, "ABI argument ranges overlap");
    }
    Ok(())
}

// ABI v1 fixes the WebGPU word in v29 order. v31 inserted CORE_FEATURES_AND_LIMITS
// before DEPTH_CLIP_CONTROL and enables it implicitly on capable devices.
const WEBGPU_V1: [wgpu::Features; 18] = [
    wgpu::Features::DEPTH_CLIP_CONTROL,
    wgpu::Features::DEPTH32FLOAT_STENCIL8,
    wgpu::Features::TEXTURE_COMPRESSION_BC,
    wgpu::Features::TEXTURE_COMPRESSION_BC_SLICED_3D,
    wgpu::Features::TEXTURE_COMPRESSION_ETC2,
    wgpu::Features::TEXTURE_COMPRESSION_ASTC,
    wgpu::Features::TEXTURE_COMPRESSION_ASTC_SLICED_3D,
    wgpu::Features::TIMESTAMP_QUERY,
    wgpu::Features::INDIRECT_FIRST_INSTANCE,
    wgpu::Features::SHADER_F16,
    wgpu::Features::RG11B10UFLOAT_RENDERABLE,
    wgpu::Features::BGRA8UNORM_STORAGE,
    wgpu::Features::FLOAT32_FILTERABLE,
    wgpu::Features::FLOAT32_BLENDABLE,
    wgpu::Features::DUAL_SOURCE_BLENDING,
    wgpu::Features::CLIP_DISTANCES,
    wgpu::Features::IMMEDIATES,
    wgpu::Features::PRIMITIVE_INDEX,
];

// v31 reused the retired Vulkan display timing and Win32 external memory bits.
const RETIRED_NATIVE: u64 = (1 << 44) | (1 << 45);

pub(crate) fn feature_words(features: wgpu::Features) -> [u64; 2] {
    let mut web = 0;
    for (bit, flag) in WEBGPU_V1.iter().enumerate() {
        if features.contains(*flag) {
            web |= 1 << bit;
        }
    }
    [features.features_wgpu.bits() & !RETIRED_NATIVE, web]
}

pub(super) fn requested_features([native, web]: [u64; 2]) -> Result<wgpu::Features> {
    let unknown = || (INVALID_ARGUMENT, "open: unknown feature bits".to_string());
    if native & RETIRED_NATIVE != 0 || web >> WEBGPU_V1.len() != 0 {
        return Err(unknown());
    }
    let mut features = wgpu::Features::from_parts(
        wgpu::FeaturesWGPU::from_bits(native).ok_or_else(unknown)?,
        wgpu::FeaturesWebGPU::empty(),
    );
    for (bit, flag) in WEBGPU_V1.iter().enumerate() {
        if web & (1 << bit) != 0 {
            features |= *flag;
        }
    }
    Ok(features)
}

pub unsafe fn open(desc: *const u8, len: usize, out: *mut u64) -> i64 {
    guard(|| {
        if desc.is_null() {
            return fail(INVALID_ARGUMENT, "open: null descriptor");
        }
        disjoint(desc as usize, len, out as usize, 8)?;
        if len != OPEN_DESCRIPTOR {
            return fail(INVALID_ARGUMENT, "open: expected a 24-byte descriptor");
        }
        let mut copy = [0; OPEN_DESCRIPTOR];
        copy.copy_from_slice(unsafe { std::slice::from_raw_parts(desc, len) });
        unsafe { out.write_unaligned(0) };
        if u32at(&copy, 0) != ABI_VERSION {
            return fail(BAD_VERSION, "open: unsupported descriptor version");
        }
        if u32at(&copy, 4) != 0 {
            return fail(INVALID_ARGUMENT, "open: reserved flags must be zero");
        }
        let features = requested_features([u64at(&copy, 8), u64at(&copy, 16)])?;
        let id = open_context(features)?;
        unsafe { out.write_unaligned(id) };
        Ok(OK)
    })
}

/// `submit_batch(ctx, batch, len)`. The batch is copied in whole before anything else, so
/// no caller pointer is retained. The complete batch is decoded and validated before any
/// effect. A refused batch changes no committed state and submits nothing.
#[cfg(feature = "test-readback")]
pub unsafe fn submit_batch(ctx: u64, batch: *const u8, len: usize) -> i64 {
    unsafe { submit(ctx, batch, len, false, |_, bytes| decode::decode(bytes)) }
}

unsafe fn submit(
    ctx: u64,
    batch: *const u8,
    len: usize,
    ordered_controls: bool,
    decode: impl FnOnce(&mut Context, &[u8]) -> VResult<Vec<Command>>,
) -> i64 {
    guard(|| {
        let held = context(ctx)?;
        let mut c = lock(&held);
        collect_loss(&mut c);
        if let Some((reason, detail)) = c.facts.lost_info() {
            return fail(
                LOST,
                format!("submit_batch: device is lost ({reason}): {detail}"),
            );
        }
        let refused = |c: &mut Context, request: u64, refusal: Refusal| {
            if matches!(refusal.rc, REFUSED | BAD_VERSION) {
                c.facts.push(Fact::text(
                    FACT_REFUSED,
                    request,
                    c.epoch,
                    refusal.reason,
                    &refusal.detail,
                ));
            }
            let rc = match (ordered_controls, refusal.rc, refusal.reason) {
                (true, REFUSED, REASON_UNSUPPORTED) => UNSUPPORTED,
                (true, REFUSED, REASON_CAPACITY) => LIMIT,
                _ => refusal.rc,
            };
            fail(rc, refusal.detail)
        };
        if len == 0 {
            return refused(
                &mut c,
                0,
                Refusal::new(REFUSED, REASON_INVALID, "truncated: empty batch"),
            );
        }
        if batch.is_null() || len > MAX_BATCH_BYTES || len > isize::MAX as usize {
            return fail(
                INVALID_ARGUMENT,
                "submit_batch: null batch or length out of range",
            );
        }
        range(batch as usize, len)?;
        // Copy-in: nothing borrowed from the caller survives this statement.
        let owned = unsafe { std::slice::from_raw_parts(batch, len) }.to_vec();
        #[cfg(test)]
        if std::mem::take(&mut c.panic_next_submit) {
            panic!("injected submit panic");
        }
        let result = match decode(&mut c, &owned) {
            Ok(commands) => match execute::execute(&mut c, &commands, ordered_controls) {
                Ok(()) => Ok(OK),
                Err((request, refusal)) => refused(&mut c, request, refusal),
            },
            Err(refusal) => refused(&mut c, 0, refusal),
        };
        let Context {
            names, resources, ..
        } = &mut *c;
        names.reap(resources);
        result
    })
}

/// `poll_facts(ctx, out, cap, written)`. Makes one non-blocking device poll, settles the
/// callbacks that fired and copies whole fact records into the caller-owned buffer.
///
/// Returns `OK` once nothing is pending, or the required length of the first record that
/// did not fit. A short buffer copies nothing of that record and consumes no fact.
pub unsafe fn poll_facts(ctx: u64, out: *mut u8, cap: usize, written: *mut u32) -> i64 {
    guard(|| {
        if written.is_null() {
            return fail(
                INVALID_ARGUMENT,
                "poll_facts: the written out parameter is null",
            );
        }
        if cap > u32::MAX as usize || (cap > 0 && out.is_null()) {
            return fail(
                INVALID_ARGUMENT,
                "poll_facts: null output buffer or capacity out of range",
            );
        }
        disjoint(out as usize, cap, written as usize, 4)?;
        unsafe { written.write_unaligned(0) };
        // Each record lands at its own offset: a later record never overwrites an earlier one.
        let copy = |at: usize, bytes: &[u8]| unsafe {
            std::ptr::copy_nonoverlapping(bytes.as_ptr(), out.add(at), bytes.len())
        };
        {
            let mut registry = registry();
            if let Some(retired) = registry.retired.get_mut(&ctx) {
                let (n, needed) = retired.facts.drain(cap, copy);
                if retired.facts.is_empty() {
                    registry.retired.remove(&ctx);
                }
                unsafe { written.write_unaligned(n as u32) };
                return Ok(needed.map_or(OK, |need| need as i64));
            }
        }
        let held = match context(ctx) {
            Err((CLOSED, _)) => return Ok(OK),
            outcome => outcome?,
        };
        let mut c = lock(&held);
        if let Err(error) = c.device.poll(wgpu::PollType::Poll) {
            lose(&mut c, 0, format!("poll failed: {error}"));
        }
        collect(&mut c);
        let (n, needed) = c.facts.drain(cap, copy);
        unsafe { written.write_unaligned(n as u32) };
        Ok(needed.map_or(OK, |need| need as i64))
    })
}

/// `close(ctx)`. Fences appends, settles in-flight facts with a bounded wait, deposits
/// `closed` and releases GPU objects child before parent. Undelivered facts stay readable
/// through `poll_facts` on the closed handle.
pub unsafe fn close(ctx: u64) -> i64 {
    guard(|| {
        let held = {
            let mut registry = registry();
            if let Some(context) = registry.contexts.get(&ctx) {
                for window in lock(context).windows.values() {
                    window.ensure_owner()?;
                }
            }
            match registry.contexts.remove(&ctx) {
                Some(held) => held,
                None if ctx != 0 && ctx <= registry.next => {
                    return fail(INVALID_CONTEXT, "close: the handle is already closed");
                }
                None => return fail(INVALID_CONTEXT, "close: invalid context"),
            }
        };
        let mutex = match Arc::try_unwrap(held) {
            Ok(mutex) => mutex,
            Err(held) => {
                registry().contexts.insert(ctx, held);
                return fail(BUSY, "close: another call still holds the handle");
            }
        };
        let mut context = mutex.into_inner().unwrap_or_else(|e| e.into_inner());
        {
            if let Err(error) = context.device.poll(wgpu::PollType::Wait {
                submission_index: None,
                timeout: Some(CLOSE_SETTLE),
            }) {
                lose(&mut context, 0, format!("the settle wait failed: {error}"));
            }
            collect(&mut context);
        }
        for (request, epoch) in std::mem::take(&mut context.awaiting) {
            context.facts.reserved(Fact::text(
                FACT_READBACK_FAILED,
                request,
                epoch,
                REASON_LOST,
                "handle closed before the readback was delivered",
            ));
        }
        // The completion watermark is a slot until drained: settle it so `closed` is
        // the last fact a reader sees, after everything that was owed before it.
        context.facts.settle();
        context
            .facts
            .reserved(Fact::new(FACT_CLOSED, 0, context.epoch, Vec::new()));
        // Child before parent: interned pipelines, then resources with their programs,
        // then the queue, then the device.
        let Context {
            slots,
            windows,
            pipelines,
            resources,
            queue,
            device,
            inbox,
            facts,
            ..
        } = context;
        drop(slots);
        drop(windows);
        drop(pipelines);
        drop(resources);
        drop(queue);
        drop(device);
        drop(inbox);
        registry().retired.insert(ctx, Retired { facts });
        Ok(OK)
    })
}

/// `attach_surface(ctx, blob, blob_len)`. Binds a host-local surface object to a symbolic
/// slot. The 8-byte blob is `version u32, slot u8, kind u8, reserved u16`. Kind 1 is offscreen.
/// Kind 2 appends a local window descriptor and requires owner-thread access.
/// A layout-2 window descriptor must carry the same slot as the batch header.
pub unsafe fn attach_surface(ctx: u64, blob: *const u8, blob_len: usize) -> i64 {
    const WINDOW_ATTACHMENT_SIZE: usize = SURFACE_DESCRIPTOR + surface::WINDOW_DESCRIPTOR_SIZE;
    guard(|| {
        let held = context(ctx)?;
        let mut c = lock(&held);
        if blob.is_null() {
            return fail(INVALID_ARGUMENT, "attach_surface: null descriptor");
        }
        if !matches!(blob_len, SURFACE_DESCRIPTOR | WINDOW_ATTACHMENT_SIZE) {
            return fail(
                UNAVAILABLE,
                "attach_surface: expected 8 bytes with an optional 40-byte window descriptor",
            );
        }
        range(blob as usize, blob_len)?;
        let copy = unsafe { std::slice::from_raw_parts(blob, blob_len) }.to_vec();
        let version = u32at(&copy, 0);
        if version != ABI_VERSION {
            return fail(
                BAD_VERSION,
                format!("attach_surface: descriptor version {version} is not {ABI_VERSION}"),
            );
        }
        let (slot, kind) = (copy[4], copy[5]);
        let reserved = u16::from_le_bytes([copy[6], copy[7]]);
        if slot == 0
            || reserved != 0
            || !matches!(
                (kind, blob_len),
                (1, SURFACE_DESCRIPTOR) | (2, WINDOW_ATTACHMENT_SIZE)
            )
        {
            return fail(
                INVALID_ARGUMENT,
                "attach_surface: invalid slot, kind, reserved bits or descriptor length",
            );
        }
        if c.slots.contains_key(&u32::from(slot)) {
            return fail(
                INVALID_ARGUMENT,
                "attach_surface: the slot already holds a surface; detach it first",
            );
        }
        if kind == 2 {
            let window_descriptor = &copy[SURFACE_DESCRIPTOR..];
            surface::window_descriptor_alpha(window_descriptor)?;
            if u32at(window_descriptor, 28) != u32::from(slot) {
                return fail(
                    UNAVAILABLE,
                    "attach_surface: window surface slot must match batch slot",
                );
            }
            surface::main_thread()?;
            let window = surface::WindowSurface::new(
                &c.gpu.instance,
                &c.gpu.adapter,
                1,
                1,
                window_descriptor,
            )
            .map_err(|(_, detail)| (REFUSED, detail))?;
            c.windows.insert(
                u32::from(slot),
                AttachedWindow {
                    owner: std::thread::current().id(),
                    surface: window,
                },
            );
        }
        c.slots.insert(
            u32::from(slot),
            Slot {
                generation: 0,
                format: 0,
                target: None,
            },
        );
        Ok(OK)
    })
}

/// `detach_surface(ctx, slot)`. Releases the host-local surface object under a slot. Its
/// in-flight frames retire by reference count.
pub unsafe fn detach_surface(ctx: u64, slot: u32) -> i64 {
    guard(|| {
        let held = context(ctx)?;
        let mut c = lock(&held);
        if let Some(window) = c.windows.get(&slot) {
            window.ensure_owner()?;
        }
        if c.slots.remove(&slot).is_none() {
            return fail(
                INVALID_ARGUMENT,
                "detach_surface: no surface is attached to this slot",
            );
        }
        c.windows.remove(&slot);
        Ok(OK)
    })
}

/// Moves what the callbacks deposited into the fact queue.
fn collect(c: &mut Context) {
    let inbox = std::mem::take(&mut *lock(&c.inbox));
    if let Some((sequence, epoch)) = inbox.completed {
        c.facts.completed(sequence, epoch);
    }
    let errors = std::mem::take(&mut lock(&c.gpu.signals).errors);
    for (code, text) in errors {
        c.facts.push(Fact::text(
            FACT_DIAGNOSTIC,
            0,
            c.epoch,
            REASON_VALIDATION,
            &format!("uncaptured error {code}: {text}"),
        ));
    }
    for mapping in inbox.mapped {
        deliver(c, mapping);
    }
    collect_loss(c);
}

fn collect_loss(c: &mut Context) {
    let signal = lock(&c.gpu.signals).lost.clone();
    if let Some((reason, detail)) = signal {
        lose(c, reason, detail);
    }
}

/// Copies a mapped readback out into sealed bytes and releases the staging buffer.
fn deliver(c: &mut Context, mapping: Mapping) {
    let readback = mapping.readback;
    let awaited = c
        .awaiting
        .iter()
        .any(|(request, _)| *request == readback.request);
    c.awaiting
        .retain(|(request, _)| *request != readback.request);
    c.staging -= readback.bytes;
    let delivered = if !awaited {
        None
    } else {
        match mapping
            .status
            .as_ref()
            .map_err(Clone::clone)
            .and_then(|()| {
                readback
                    .buffer
                    .get_mapped_range(..)
                    .map_err(|e| e.to_string())
            }) {
            Err(detail) => Some(Fact::text(
                FACT_READBACK_FAILED,
                readback.request,
                mapping.epoch,
                REASON_INTERNAL,
                &detail,
            )),
            Ok(view) => {
                let stride = readback.stride as usize;
                let row = readback.row_bytes as usize;
                let mut bytes = Vec::with_capacity(row * readback.rows as usize);
                for index in 0..readback.rows as usize {
                    bytes.extend_from_slice(&view[index * stride..index * stride + row]);
                }
                drop(view);
                let mut payload = vec![readback.format];
                payload.extend(readback.stride.to_le_bytes());
                payload.extend(readback.width.to_le_bytes());
                payload.extend(readback.height.to_le_bytes());
                payload.extend((bytes.len() as u32).to_le_bytes());
                payload.extend(pair_bytes(readback.offset));
                payload.extend(readback.row_bytes.to_le_bytes());
                payload.extend(bytes);
                Some(Fact::new(
                    FACT_READBACK_READY,
                    readback.request,
                    mapping.epoch,
                    payload,
                ))
            }
        }
    };
    if mapping.status.is_ok() {
        readback.buffer.unmap();
    }
    if let Some(fact) = delivered {
        c.facts.reserved(fact);
    }
}

/// Loss isolates the epoch: it is latched once and cancels every delivery still owed.
fn lose(c: &mut Context, reason: u32, detail: String) {
    if c.facts.lost(reason, c.epoch, detail) {
        for (request, epoch) in std::mem::take(&mut c.awaiting) {
            c.facts.reserved(Fact::text(
                FACT_READBACK_FAILED,
                request,
                epoch,
                REASON_LOST,
                "device is lost; delivery is cancelled",
            ));
        }
    }
}
