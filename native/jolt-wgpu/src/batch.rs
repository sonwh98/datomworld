//! P3 U0 shape model of the P3 minimal batch ABI (`docs/design/dao.nao.wgpu.md` §6.1).
//!
//! Compiled only with the `test-readback` feature. It exports no C symbol: the real FFI
//! is U2's work. `probes/batch_abi_capability_matrix.rs` and
//! `probes/batch_abi_lifecycle.rs` call the eight entries below so the ABI's assumptions
//! are validated on hardware first:
//!
//! * `abi_version` and `last_error` work before any context exists. The diagnostic is
//!   bounded and thread-local, so callers on different threads never read each other's.
//! * `open` copies its descriptor and returns the opaque context through a caller-owned
//!   out parameter. Device capability is a `ready` fact, not a query.
//! * `submit_batch(ctx, ptr, len)` copies the whole batch before returning and keeps no
//!   caller pointer. The complete batch is decoded and validated before any effect, and
//!   a batch performs at most one queue submission: one submission crosses once.
//! * `poll_facts(ctx, out, cap, written)` makes one non-blocking device poll and copies
//!   whole fact records into the caller-owned buffer. A record that does not fit is
//!   reported by its required length and is not consumed.
//! * No entry unwinds. A panic becomes `PANIC` plus a bounded diagnostic and leaves the
//!   context usable.
//! * `close` fences appends, settles in-flight facts, deposits `closed` and releases
//!   GPU objects child before parent.
//!
//! Status codes classify into facts:
//!
//! | status | meaning | fact |
//! |---|---|---|
//! | `OK` | accepted | `submitted`, then `presented`, `completed`, `readback-ready` or `readback-failed` |
//! | `REFUSED` | definite pre-dispatch rejection, zero effects | `refused` |
//! | `BAD_VERSION` | batch or descriptor version is unsupported | `refused` |
//! | `CAPACITY` | a budget is exhausted: drain with `poll_facts`, then retry the identical batch | none |
//! | `ACCEPTANCE_UNKNOWN` | dispatch attempted, acceptance unproven; the epoch is isolated | `acceptance-unknown` |
//! | `LOST` | the device is lost | `lost`, already queued |
//! | `CLOSED` | the handle is closed to writes | `closed`, already queued |
//! | `INVALID_ARGUMENT`, `INVALID_CONTEXT`, `UNAVAILABLE`, `PANIC` | pointer/length, handle, open and panic faults | none |
//!
//! # Batch, version 1
//!
//! A shape model, not a transport codec. U1 owns the wire
//! (`docs/design/dao.nao.wgpu.flat-codec.md`) and U2 swaps this reader for it. The
//! envelope repeats U1's framing fields under a different magic, so model bytes can never
//! be mistaken for transport bytes. Integers are little-endian, alignment is one byte and
//! there is no padding.
//!
//! | offset | width | meaning |
//! |---:|---:|---|
//! | 0 | 4 | ASCII `DWG0` |
//! | 4 | 2 | version, exactly 1 |
//! | 6 | 2 | reserved, exactly zero |
//! | 8 | 4 | total byte length, including this header |
//! | 12 | 4 | command count, 0..=4096 |
//!
//! Each command is a u32 record length and then that many bytes:
//! `tag u8, epoch u32, request_lo u32, request_hi u32` and the command's fields. Requests,
//! offsets and sizes are checked `[lo hi]` u32 pairs. Enum tables are closed: an unknown
//! ordinal refuses the whole batch. Counts are u16; a name is `len u8` and UTF-8; a blob
//! is `len u32` and bytes, 32 MiB at most per batch.
//!
//! | tag | command | fields after the common prefix |
//! |---|---|---|
//! | 0x01 | surface control | slot u8, action u8 (1 configure, 2 detach), generation u32, width u32, height u32, format u8 |
//! | 0x02 | buffer put | id u64, usage u32, size pair, data blob |
//! | 0x03 | texture put | id u64, format u8, width u32, height u32, mips u8, samples u8, usage u32, bytes-per-row u32, data blob (mip 0) |
//! | 0x04 | release | id u64 |
//! | 0x05 | program | id u64, WGSL text, binding rows, vertex-buffer rows |
//! | 0x06 | pass | flags u8, slot u8, generation u32, uploads, render steps |
//! | 0x07 | readback | source u8 (0 surface, 1 texture, 2 buffer), slot u8, resource u64, mip u8, aspect u8, x y width height u32, offset pair, size u32, format u8 |
//!
//! | row | layout |
//! |---|---|
//! | binding | `group u8, binding u8, kind u8, visibility u8, sample u8, flags u8` |
//! | vertex buffer | `stride u32, step u8, attr_count u8`, then `location u8, offset u32, format u8` per attribute |
//! | upload | `kind u8 (1 buffer, 2 texture), resource u64`; then buffer `offset pair, data blob`, or texture `mip u8, x u32, y u32, width u32, height u32, bytes-per-row u32, data blob` |
//! | color target | `presence u8, target u8 (0 surface, 1 resource), resource u64, mip u8, load u8, store u8, clear f32 x4` |
//! | depth target | `presence u8, resource u64, load u8, store u8, clear f32` |
//! | op | `program u64, vs name, fs name, compare u8, write u8, blend u8, bind_count u16, vertex_count u16, index u8 (0 none, 2 uint16, 4 uint32), count u32, instances u32, first u32, base_vertex i32, first_instance u32`, then bind rows, vertex rows and the index row |
//! | bind | `group u8, binding u8, kind u8`; buffer `offset pair, dynamic u32, size u32`; texture `resource u64, mip u8, mips u8, aspect u8`; sampler `mag u8, min u8, mip u8, address u8, kind u8` |
//! | vertex | `slot u8, resource u64, offset pair, size u32` |
//! | index | `resource u64, offset pair, size u32` |
//!
//! Enum tables: buffer usage 1 copy-src, 2 copy-dst, 4 index, 8 vertex, 16 uniform, 32
//! storage, 64 map-read. Texture usage 1 copy-src, 2 copy-dst, 4 sampled, 8
//! storage-binding, 16 render-attachment. Format 1 rgba8unorm, 2 bgra8unorm, 3
//! rgba16float, 4 rgba32float, 5 depth24plus, 6 depth24plus-stencil8, 7 r8unorm, 8
//! rg8unorm, 9 r16uint, 10 r32uint, 11 depth32float, 12 r32float. Binding kind 1 uniform,
//! 2 storage, 3 read-only-storage, 4 texture, 5 sampler. Visibility 1 vertex, 2 fragment,
//! 4 compute. Sample type 0 float filterable, 1 float unfilterable, 2 depth, 3 sint, 4
//! uint; a sampler carries 1 filtering or 2 non-filtering there. Vertex format 1 float32,
//! 2 float32x2, 3 float32x3, 4 float32x4, 5 uint32, 6 uint32x2, 7 uint32x4, 8 unorm8x4, 9
//! uint16x4, 10 sint32. Vertex step 1 per vertex, 2 per instance. Blend 1 straight-alpha
//! over, 2 premultiplied over. Compare 0 always, 1 less, 2 less-equal, 3 greater, 4
//! greater-equal, 5 equal, 6 not-equal, 7 never. Load 0 load, 1 clear. Store 1 store, 2
//! discard. Aspect 0 all, 1 depth-only, 2 stencil-only. Filter 0 nearest, 1 linear.
//! Address 0 clamp-to-edge, 1 repeat, 2 mirror-repeat. Pass flags: bit 0 present, bit 6
//! probe hook fail-presentation-after-acceptance, bit 7 probe hook
//! panic-inside-the-boundary.
//!
//! # Facts
//!
//! A fact record is `kind u16, reserved u16, request_lo u32, request_hi u32, epoch u32,
//! payload_len u32` and then the payload. Kinds follow the fourteen
//! `:dao.nao.wgpu/event` keywords: 1 ready, 3 submitted, 4 acceptance-unknown, 6
//! presented, 7 completed, 8 readback-ready, 9 readback-failed, 10 refused, 12
//! diagnostic, 13 lost, 14 closed.
//!
//! | kind | payload |
//! |---|---|
//! | ready | `epoch u32, backend u8 (1 Vulkan, 2 Metal, 3 Dx12), name_len u16, name, features u32 x2, min-uniform-offset u32, min-storage-offset u32, max-texture-dimension u32, max-buffer pair, format_count u8`, rows `format u8, flags u8`, then `external u8` |
//! | submitted, completed | `sequence pair` |
//! | presented | `slot u8, generation u32, result u8 (1 ok, 3 failed), milestone u8, reason u8` |
//! | readback-ready | `format u8 (0 for a buffer), stride u32, width u32, height u32, byte_len u32, offset pair`, then the bytes |
//! | refused, readback-failed, diagnostic, acceptance-unknown | `reason u8, detail_len u16, detail` |
//! | lost | `reason u32, detail_len u16, detail` |
//!
//! Format-row flags: 1 renderable, 2 blendable, 4 filterable, 8 copy-source, 16 4x
//! multisample. External bits: 1 `EXTERNAL_TEXTURE` feature, 2 NV12 format feature, 4
//! P010 format feature, 8 NV12 sampleable, 16 P010 sampleable. Reasons follow the closed
//! `reason` table of §3.3: 1 invalid, 2 unsupported, 3 stale, 4 capacity, 7 lost, 8
//! validation, 10 internal.
//!
//! # Not modelled
//!
//! Residency ledger, eviction, request deduplication, revision guards, leases, compute
//! steps, storage textures, real swapchains and device-loss recovery. They belong to U2,
//! U3 and U4. The two probe hooks exist only because this module is never built without
//! `test-readback`.
#![allow(clippy::too_many_arguments)]
use super::*;
use std::collections::VecDeque;

pub(crate) mod decode;
mod execute;

use decode::Command;
use execute::{Inbox, Mapping, PipelineKey, Resource, Slot};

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
const CLOSE_SETTLE: std::time::Duration = std::time::Duration::from_secs(30);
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
    if buf.is_null() {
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
    match catch_unwind(AssertUnwindSafe(f)) {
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
const FORMATS: [(u8, wgpu::TextureFormat); 12] = [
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
pub(crate) struct Context {
    epoch: u32,
    device: wgpu::Device,
    queue: wgpu::Queue,
    limits: execute::Limits,
    features: wgpu::Features,
    resources: HashMap<u64, Resource>,
    pipelines: HashMap<PipelineKey, wgpu::RenderPipeline>,
    slots: HashMap<u32, Slot>,
    sequence: u64,
    facts: FactQueue,
    inbox: Arc<Mutex<Inbox>>,
    /// Readbacks whose mapping has not fired yet: (request, epoch).
    awaiting: Vec<(u64, u32)>,
    staging: u64,
    /// Set when a dispatch was attempted and its acceptance stays unproven.
    isolated: Option<String>,
}

/// A closed handle keeps its undelivered facts readable.
struct Retired {
    facts: FactQueue,
}

/// Contexts are process scoped and opaque. An entry serializes the calls on one context.
#[derive(Default)]
struct Registry {
    next: u64,
    epoch: u32,
    contexts: HashMap<u64, Arc<Mutex<Context>>>,
    retired: HashMap<u64, Retired>,
}

static REGISTRY: OnceLock<Mutex<Registry>> = OnceLock::new();

fn registry() -> MutexGuard<'static, Registry> {
    lock(REGISTRY.get_or_init(|| Mutex::new(Registry::default())))
}

/// A closed handle reports `CLOSED` rather than `INVALID_CONTEXT`.
fn context(id: u64) -> Result<Arc<Mutex<Context>>> {
    let registry = registry();
    match registry.contexts.get(&id) {
        Some(held) => Ok(held.clone()),
        None if registry.retired.contains_key(&id) => {
            Err((CLOSED, "the handle is closed to writes".into()))
        }
        None => Err((INVALID_CONTEXT, "invalid context".into())),
    }
}

fn error_class(error: &wgpu::Error) -> i32 {
    match error {
        wgpu::Error::Validation { .. } => -7,
        _ => -5,
    }
}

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
    payload.extend((name.len() as u16).to_le_bytes());
    payload.extend(name.as_bytes());
    // Each wgpu feature word is 64 bits; every defined bit fits its low half.
    let [word0, word1] = features.bits().0;
    payload.extend((word0 as u32).to_le_bytes());
    payload.extend((word1 as u32).to_le_bytes());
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
    Fact::new(FACT_READY, 0, epoch, payload)
}

fn open_context(features: wgpu::Features) -> Result<u64> {
    let instance = wgpu::Instance::new(wgpu::InstanceDescriptor::new_without_display_handle());
    let adapter =
        pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions::default()))
            .map_err(|e| (UNAVAILABLE, format!("open: no adapter: {e}")))?;
    let info = adapter.get_info();
    if !adapter.features().contains(features) {
        return fail(
            UNAVAILABLE,
            format!("open: requested features unavailable on {}", info.name),
        );
    }
    // Ask for the selected adapter's real limits, as the layout-2 seam does.
    let limits = adapter.limits();
    let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("jolt-wgpu batch probe"),
        required_features: features,
        required_limits: limits.clone(),
        ..Default::default()
    }))
    .map_err(|e| (UNAVAILABLE, format!("open: device request failed: {e}")))?;
    let mut registry = registry();
    let epoch = registry
        .epoch
        .checked_add(1)
        .ok_or_else(|| (UNAVAILABLE, "open: device epochs exhausted".into()))?;
    let id = registry
        .next
        .checked_add(1)
        .ok_or_else(|| (UNAVAILABLE, "open: context IDs exhausted".into()))?;
    // Backend callbacks only deposit. The default handler panics, which must never
    // cross the boundary.
    let inbox = Arc::new(Mutex::new(Inbox::default()));
    let errors = inbox.clone();
    device.on_uncaptured_error(Arc::new(move |error| {
        lock(&errors)
            .errors
            .push((error_class(&error), error.to_string()));
    }));
    let lost = inbox.clone();
    device.set_device_lost_callback(move |reason, detail| {
        lock(&lost).lost.push((reason as u32, detail));
    });
    let ready = ready_fact(epoch, &info, &adapter, features, &limits);
    let mut context = Context {
        epoch,
        device,
        queue,
        limits: execute::Limits {
            uniform: limits.min_uniform_buffer_offset_alignment,
            storage: limits.min_storage_buffer_offset_alignment,
            texture: limits.max_texture_dimension_2d,
            buffer: limits.max_buffer_size,
        },
        features,
        resources: HashMap::new(),
        pipelines: HashMap::new(),
        slots: HashMap::new(),
        sequence: 0,
        facts: FactQueue::default(),
        inbox,
        awaiting: Vec::new(),
        staging: 0,
        isolated: None,
    };
    context.facts.reserved(ready);
    registry.epoch = epoch;
    registry.next = id;
    registry.contexts.insert(id, Arc::new(Mutex::new(context)));
    Ok(id)
}

/// `open(desc, desc_len, out_ctx)`. The 24-byte descriptor is `version u32, flags u32,
/// feature_word0 u32, feature_word1 u32, reserved u32 x2`, all zero except the version and
/// the requested wgpu feature words. It is copied before anything else and the new context
/// is returned through the caller-owned out parameter.
pub unsafe fn open(desc: *const u8, desc_len: usize, out_ctx: *mut u64) -> i64 {
    guard(|| {
        if out_ctx.is_null() {
            return fail(INVALID_ARGUMENT, "open: the context out parameter is null");
        }
        unsafe { *out_ctx = 0 };
        if desc_len != OPEN_DESCRIPTOR {
            return fail(INVALID_ARGUMENT, "open: the descriptor must be 24 bytes");
        }
        if desc.is_null() {
            return fail(INVALID_ARGUMENT, "open: null descriptor");
        }
        let mut copy = [0u8; OPEN_DESCRIPTOR];
        copy.copy_from_slice(unsafe { std::slice::from_raw_parts(desc, desc_len) });
        let version = u32at(&copy, 0);
        if version != ABI_VERSION {
            return fail(
                BAD_VERSION,
                format!("open: descriptor version {version} is not {ABI_VERSION}"),
            );
        }
        if u32at(&copy, 4) != 0 || u32at(&copy, 16) != 0 || u32at(&copy, 20) != 0 {
            return fail(INVALID_ARGUMENT, "open: nonzero flags or reserved fields");
        }
        let mut bits = wgpu::Features::empty().bits();
        bits.0 = [u64::from(u32at(&copy, 8)), u64::from(u32at(&copy, 12))];
        let Some(features) = wgpu::Features::from_bits(bits) else {
            return fail(INVALID_ARGUMENT, "open: unknown feature bits");
        };
        let opened = open_context(features);
        if let Ok(id) = opened {
            unsafe { *out_ctx = id };
        }
        opened.map(|_| OK)
    })
}

/// `submit_batch(ctx, batch, len)`. The batch is copied in whole before anything else, so
/// no caller pointer is retained. The complete batch is decoded and validated before any
/// effect. A refused batch changes no committed state and submits nothing.
pub unsafe fn submit_batch(ctx: u64, batch: *const u8, len: usize) -> i64 {
    guard(|| {
        let held = context(ctx)?;
        let mut c = lock(&held);
        if let Some((reason, detail)) = c.facts.lost_info() {
            return fail(
                LOST,
                format!("submit_batch: device is lost ({reason}): {detail}"),
            );
        }
        if let Some(detail) = &c.isolated {
            return fail(
                ACCEPTANCE_UNKNOWN,
                format!("submit_batch: an earlier dispatch has unknown acceptance; the epoch is isolated: {detail}"),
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
            fail(refusal.rc, refusal.detail)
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
        // Copy-in: nothing borrowed from the caller survives this statement.
        let owned = unsafe { std::slice::from_raw_parts(batch, len) }.to_vec();
        match decode::decode(&owned) {
            Ok(commands) => match execute::execute(&mut c, &commands) {
                Ok(()) => Ok(OK),
                Err((request, refusal)) => refused(&mut c, request, refusal),
            },
            Err(refusal) => refused(&mut c, 0, refusal),
        }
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
        unsafe { *written = 0 };
        if cap > u32::MAX as usize || (cap > 0 && out.is_null()) {
            return fail(
                INVALID_ARGUMENT,
                "poll_facts: null output buffer or capacity out of range",
            );
        }
        // Each record lands at its own offset: a later record never overwrites an earlier one.
        let copy = |at: usize, bytes: &[u8]| unsafe {
            std::ptr::copy_nonoverlapping(bytes.as_ptr(), out.add(at), bytes.len())
        };
        {
            let mut registry = registry();
            if let Some(retired) = registry.retired.get_mut(&ctx) {
                let (n, needed) = retired.facts.drain(cap, copy);
                unsafe { *written = n as u32 };
                return Ok(needed.map_or(OK, |need| need as i64));
            }
        }
        let held = context(ctx)?;
        let mut c = lock(&held);
        if let Err(error) = c.device.poll(wgpu::PollType::Poll) {
            lose(&mut c, 0, format!("poll failed: {error}"));
        }
        collect(&mut c);
        let (n, needed) = c.facts.drain(cap, copy);
        unsafe { *written = n as u32 };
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
            match registry.contexts.remove(&ctx) {
                Some(held) => held,
                None if registry.retired.contains_key(&ctx) => {
                    return fail(INVALID_CONTEXT, "close: the handle is already closed");
                }
                None => return fail(INVALID_CONTEXT, "close: invalid context"),
            }
        };
        let mutex = match Arc::try_unwrap(held) {
            Ok(mutex) => mutex,
            Err(held) => {
                registry().contexts.insert(ctx, held);
                return fail(
                    INVALID_ARGUMENT,
                    "close: another call still holds the handle",
                );
            }
        };
        let mut context = mutex.into_inner().unwrap_or_else(|e| e.into_inner());
        if context.facts.lost_info().is_none() {
            if let Err(error) = context.device.poll(wgpu::PollType::Wait {
                submission_index: None,
                timeout: Some(CLOSE_SETTLE),
            }) {
                lose(&mut context, 0, format!("the settle wait failed: {error}"));
            }
            collect(&mut context);
        }
        for (request, epoch) in std::mem::take(&mut context.awaiting) {
            context.facts.push(Fact::text(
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
            pipelines,
            resources,
            queue,
            device,
            inbox,
            facts,
            ..
        } = context;
        drop(slots);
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
/// slot. The 8-byte blob is `version u32, slot u8, kind u8, reserved u16`. Only kind 1, an
/// offscreen target, is modelled: window handles stay host-local in the real seam.
pub unsafe fn attach_surface(ctx: u64, blob: *const u8, blob_len: usize) -> i64 {
    guard(|| {
        let held = context(ctx)?;
        let mut c = lock(&held);
        if blob_len != SURFACE_DESCRIPTOR || blob.is_null() {
            return fail(
                INVALID_ARGUMENT,
                "attach_surface: the descriptor must be 8 bytes",
            );
        }
        let mut copy = [0u8; SURFACE_DESCRIPTOR];
        copy.copy_from_slice(unsafe { std::slice::from_raw_parts(blob, blob_len) });
        let version = u32at(&copy, 0);
        if version != ABI_VERSION {
            return fail(
                BAD_VERSION,
                format!("attach_surface: descriptor version {version} is not {ABI_VERSION}"),
            );
        }
        let (slot, kind) = (copy[4], copy[5]);
        let reserved = u16::from_le_bytes([copy[6], copy[7]]);
        if slot == 0 || kind != 1 || reserved != 0 {
            return fail(
                INVALID_ARGUMENT,
                "attach_surface: the slot must be nonzero, the kind offscreen and reserved zero",
            );
        }
        if c.slots.contains_key(&u32::from(slot)) {
            return fail(
                INVALID_ARGUMENT,
                "attach_surface: the slot already holds a surface; detach it first",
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
        if c.slots.remove(&slot).is_none() {
            return fail(
                INVALID_ARGUMENT,
                "detach_surface: no surface is attached to this slot",
            );
        }
        Ok(OK)
    })
}

/// Moves what the callbacks deposited into the fact queue.
fn collect(c: &mut Context) {
    let inbox = std::mem::take(&mut *lock(&c.inbox));
    for (sequence, epoch) in inbox.completed {
        c.facts.completed(sequence, epoch);
    }
    for (code, text) in inbox.errors {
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
    for (reason, detail) in inbox.lost {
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
        match &mapping.status {
            Err(detail) => Some(Fact::text(
                FACT_READBACK_FAILED,
                readback.request,
                mapping.epoch,
                REASON_INTERNAL,
                detail,
            )),
            Ok(()) => {
                let view = readback.buffer.get_mapped_range(..);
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
        c.facts.push(fact);
    }
}

/// Loss isolates the epoch: it is latched once and cancels every delivery still owed.
fn lose(c: &mut Context, reason: u32, detail: String) {
    if c.facts.lost(reason, c.epoch, detail) {
        for (request, epoch) in std::mem::take(&mut c.awaiting) {
            c.facts.push(Fact::text(
                FACT_READBACK_FAILED,
                request,
                epoch,
                REASON_LOST,
                "device is lost; delivery is cancelled",
            ));
        }
    }
}
