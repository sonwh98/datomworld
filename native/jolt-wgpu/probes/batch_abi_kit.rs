//! Encoder and fact reader shared by the P3 U0 batch-ABI probes.
//!
//! The probes build every exercise as command records, hand the assembled batch to the
//! eight-entry façade and read facts back, so nothing here touches wgpu directly.
#![allow(dead_code)]
#![allow(clippy::too_many_arguments)]

use super::shim::batch;
use std::time::Duration;

pub const CREATE_RETRIES: u32 = 3;

// Format ordinals of the model's table.
pub const RGBA8: u8 = 1;
pub const RGBA16F: u8 = 3;
pub const RGBA32F: u8 = 4;
pub const DEPTH24: u8 = 5;
pub const R8: u8 = 7;
pub const RG8: u8 = 8;
pub const R16U: u8 = 9;
pub const R32U: u8 = 10;
pub const DEPTH32F: u8 = 11;
pub const R32F: u8 = 12;

pub const LOAD: u8 = 0;
pub const CLEAR: u8 = 1;
pub const STORE: u8 = 1;
pub const TARGET_RESOURCE: u8 = 1;
pub const SOURCE_TEXTURE: u8 = 1;
pub const SOURCE_BUFFER: u8 = 2;

/// Little-endian appends onto a record.
pub trait Push {
    fn u8(&mut self, value: u8) -> &mut Self;
    fn u32(&mut self, value: u32) -> &mut Self;
    fn i32(&mut self, value: i32) -> &mut Self;
    fn f32(&mut self, value: f32) -> &mut Self;
    fn id(&mut self, value: u64) -> &mut Self;
    /// A checked `[lo hi]` u32 pair.
    fn pair(&mut self, value: u64) -> &mut Self;
    fn count(&mut self, value: usize) -> &mut Self;
    fn name(&mut self, value: &str) -> &mut Self;
    fn text(&mut self, value: &str) -> &mut Self;
    fn blob(&mut self, value: &[u8]) -> &mut Self;
}

impl Push for Vec<u8> {
    fn u8(&mut self, value: u8) -> &mut Self {
        self.extend(value.to_le_bytes());
        self
    }

    fn u32(&mut self, value: u32) -> &mut Self {
        self.extend(value.to_le_bytes());
        self
    }

    fn i32(&mut self, value: i32) -> &mut Self {
        self.extend(value.to_le_bytes());
        self
    }

    fn f32(&mut self, value: f32) -> &mut Self {
        self.extend(value.to_le_bytes());
        self
    }

    fn id(&mut self, value: u64) -> &mut Self {
        self.extend(value.to_le_bytes());
        self
    }

    fn pair(&mut self, value: u64) -> &mut Self {
        self.u32(value as u32).u32((value >> 32) as u32)
    }

    fn count(&mut self, value: usize) -> &mut Self {
        self.extend((value as u16).to_le_bytes());
        self
    }

    fn name(&mut self, value: &str) -> &mut Self {
        self.u8(value.len() as u8).extend(value.as_bytes());
        self
    }

    fn text(&mut self, value: &str) -> &mut Self {
        self.u32(value.len() as u32).extend(value.as_bytes());
        self
    }

    fn blob(&mut self, value: &[u8]) -> &mut Self {
        self.u32(value.len() as u32).extend(value);
        self
    }
}

/// Every record starts `tag u8, epoch u32, request pair`.
fn command(tag: u8, epoch: u32, request: u64) -> Vec<u8> {
    let mut record = Vec::new();
    record.u8(tag).u32(epoch).pair(request);
    record
}

/// In-band surface control: configure (1) or detach (2).
pub fn surface(
    epoch: u32,
    request: u64,
    slot: u8,
    action: u8,
    generation: u32,
    width: u32,
    height: u32,
    format: u8,
) -> Vec<u8> {
    let mut record = command(0x01, epoch, request);
    record
        .u8(slot)
        .u8(action)
        .u32(generation)
        .u32(width)
        .u32(height)
        .u8(format);
    record
}

pub fn buffer(epoch: u32, request: u64, id: u64, usage: u32, size: u64, data: &[u8]) -> Vec<u8> {
    let mut record = command(0x02, epoch, request);
    record.id(id).u32(usage).pair(size).blob(data);
    record
}

/// A texture put; `data` is mip 0 with rows of `bytes_per_row` bytes.
#[allow(clippy::too_many_arguments)]
pub fn texture(
    epoch: u32,
    request: u64,
    id: u64,
    format: u8,
    width: u32,
    height: u32,
    mips: u8,
    usage: u32,
    bytes_per_row: u32,
    data: &[u8],
) -> Vec<u8> {
    let mut record = command(0x03, epoch, request);
    record
        .id(id)
        .u8(format)
        .u32(width)
        .u32(height)
        .u8(mips)
        .u8(1)
        .u32(usage)
        .u32(bytes_per_row)
        .blob(data);
    record
}

pub fn release(epoch: u32, request: u64, id: u64) -> Vec<u8> {
    command(0x04, epoch, request).id(id).clone()
}

/// A vertex-buffer declaration of a program.
#[derive(Clone)]
pub struct VertexSpec {
    pub stride: u32,
    pub step: u8,
    pub attrs: Vec<(u8, u32, u8)>,
}

impl VertexSpec {
    /// Attributes `(location, offset, format)` of a per-vertex buffer.
    pub fn per_vertex(stride: u32, attrs: &[(u8, u32, u8)]) -> Self {
        Self {
            stride,
            step: 1,
            attrs: attrs.to_vec(),
        }
    }
}

/// A program with explicit `:bindings` and `:vertex`. A binding row is
/// `group, binding, kind, visibility, sample, flags`.
pub fn program(
    epoch: u32,
    request: u64,
    id: u64,
    wgsl: &str,
    bindings: &[[u8; 6]],
    vertex: &[VertexSpec],
) -> Vec<u8> {
    let mut record = command(0x05, epoch, request);
    record.id(id).text(wgsl).count(bindings.len());
    for row in bindings {
        for byte in row {
            record.u8(*byte);
        }
    }
    record.count(vertex.len());
    for spec in vertex {
        record
            .u32(spec.stride)
            .u8(spec.step)
            .count(spec.attrs.len());
        for (location, offset, format) in &spec.attrs {
            record.u8(*location).u32(*offset).u8(*format);
        }
    }
    record
}

/// A readback of a texture subresource, a buffer range or the surface of `slot`.
#[allow(clippy::too_many_arguments)]
pub fn readback(
    epoch: u32,
    request: u64,
    source: u8,
    slot: u8,
    resource: u64,
    mip: u8,
    aspect: u8,
    rect: [u32; 4],
    offset: u64,
    size: u32,
    format: u8,
) -> Vec<u8> {
    let mut record = command(0x07, epoch, request);
    record.u8(source).u8(slot).pair(resource).u8(mip).u8(aspect);
    for value in rect {
        record.u32(value);
    }
    record.pair(offset).u32(size).u8(format);
    record
}

// Pass rows -------------------------------------------------------------------
pub const PRESENT: u8 = 0x01;
pub const FAIL_PRESENT: u8 = 0x40;
pub const PANIC: u8 = 0x80;

pub fn upload_buffer(id: u64, offset: u64, data: &[u8]) -> Vec<u8> {
    let mut row = Vec::new();
    row.u8(1).id(id).pair(offset).blob(data);
    row
}

#[allow(clippy::too_many_arguments)]
pub fn upload_texture(
    id: u64,
    mip: u8,
    origin: [u32; 2],
    extent: [u32; 2],
    bytes_per_row: u32,
    data: &[u8],
) -> Vec<u8> {
    let mut row = Vec::new();
    row.u8(2).id(id).u8(mip);
    for value in origin.into_iter().chain(extent) {
        row.u32(value);
    }
    row.u32(bytes_per_row).blob(data);
    row
}

/// The step's color target row: `target u8 (0 surface, 1 resource), resource u64,
/// mip u8, load u8, store u8, clear f32 x4`. The step writes the presence byte.
#[allow(clippy::too_many_arguments)]
pub fn color(
    surface: bool,
    resource: u64,
    mip: u8,
    load: u8,
    store: u8,
    clear: [f32; 4],
) -> Vec<u8> {
    let mut row = Vec::new();
    row.u8(u8::from(!surface))
        .id(resource)
        .u8(mip)
        .u8(load)
        .u8(store);
    for value in clear {
        row.f32(value);
    }
    row
}

/// The step's depth target row: `resource u64, load u8, store u8, clear f32`.
pub fn depth(resource: u64, load: u8, store: u8, clear: f32) -> Vec<u8> {
    let mut row = Vec::new();
    row.id(resource).u8(load).u8(store).f32(clear);
    row
}

pub fn bind_buffer(
    group: u8,
    binding: u8,
    id: u64,
    offset: u64,
    dynamic: u32,
    size: u32,
) -> Vec<u8> {
    let mut row = Vec::new();
    row.u8(group)
        .u8(binding)
        .u8(1)
        .id(id)
        .pair(offset)
        .u32(dynamic)
        .u32(size);
    row
}

pub fn bind_texture(group: u8, binding: u8, id: u64, mip: u8, mips: u8, aspect: u8) -> Vec<u8> {
    let mut row = Vec::new();
    row.u8(group)
        .u8(binding)
        .u8(2)
        .id(id)
        .u8(mip)
        .u8(mips)
        .u8(aspect);
    row
}

/// `kind` is 1 filtering or 2 non-filtering; filters 0 nearest, 1 linear.
pub fn bind_sampler(
    group: u8,
    binding: u8,
    mag: u8,
    min: u8,
    mip: u8,
    address: u8,
    kind: u8,
) -> Vec<u8> {
    let mut row = Vec::new();
    row.u8(group)
        .u8(binding)
        .u8(3)
        .u8(mag)
        .u8(min)
        .u8(mip)
        .u8(address)
        .u8(kind);
    row
}

pub fn vertex(slot: u8, id: u64, offset: u64, size: u32) -> Vec<u8> {
    let mut row = Vec::new();
    row.u8(slot).id(id).pair(offset).u32(size);
    row
}

/// An index-buffer row: `resource u64, offset pair, size u32`. The index format travels
/// in the op (2 uint16, 4 uint32).
pub fn index(id: u64, offset: u64, size: u32) -> Vec<u8> {
    let mut row = Vec::new();
    row.id(id).pair(offset).u32(size);
    row
}

/// One draw of a render step.
#[derive(Default)]
pub struct Op {
    pub program: u64,
    pub vs: &'static str,
    pub fs: &'static str,
    pub compare: u8,
    pub write: u8,
    pub blend: u8,
    pub binds: Vec<Vec<u8>>,
    pub vertices: Vec<Vec<u8>>,
    pub index: Option<(Vec<u8>, u8)>,
    pub count: u32,
    pub instances: u32,
    pub first: u32,
    pub base_vertex: i32,
    pub first_instance: u32,
}

pub fn op(program: u64, vs: &'static str, fs: &'static str) -> Op {
    Op {
        program,
        vs,
        fs,
        instances: 1,
        ..Default::default()
    }
}

impl Op {
    pub fn bind(mut self, row: Vec<u8>) -> Self {
        self.binds.push(row);
        self
    }

    pub fn vertex_buffer(mut self, row: Vec<u8>) -> Self {
        self.vertices.push(row);
        self
    }

    pub fn indices(mut self, row: Vec<u8>, format: u8) -> Self {
        self.index = Some((row, format));
        self
    }

    pub fn depth_state(mut self, compare: u8, write: u8) -> Self {
        self.compare = compare;
        self.write = write;
        self
    }

    pub fn blending(mut self, mode: u8) -> Self {
        self.blend = mode;
        self
    }

    pub fn vertices(mut self, count: u32) -> Self {
        self.count = count;
        self
    }
}

/// A render step: an optional color row, an optional depth row and its ops in order.
pub fn step(color: Option<Vec<u8>>, depth: Option<Vec<u8>>, ops: Vec<Op>) -> Vec<u8> {
    let mut record = Vec::new();
    match &color {
        Some(row) => {
            record.u8(1).extend(row);
        }
        None => {
            record.u8(0);
        }
    }
    match &depth {
        Some(row) => {
            record.u8(1).extend(row);
        }
        None => {
            record.u8(0);
        }
    }
    record.count(ops.len());
    for op in ops {
        record
            .id(op.program)
            .name(op.vs)
            .name(op.fs)
            .u8(op.compare)
            .u8(op.write)
            .u8(op.blend)
            .count(op.binds.len())
            .count(op.vertices.len());
        let (indexed, format) = match op.index {
            Some((_, format)) => (true, format),
            None => (false, 0),
        };
        record
            .u8(format)
            .u32(op.count)
            .u32(op.instances)
            .u32(op.first)
            .i32(op.base_vertex)
            .u32(op.first_instance);
        for row in op.binds.into_iter().chain(op.vertices) {
            record.extend(row);
        }
        if indexed {
            let (row, _) = op.index.expect("indexed");
            record.extend(row);
        }
    }
    record
}

/// One pass: the frame's uploads and ordered render steps, at most one per batch.
pub fn pass(
    epoch: u32,
    request: u64,
    flags: u8,
    slot: u8,
    generation: u32,
    uploads: Vec<Vec<u8>>,
    steps: Vec<Vec<u8>>,
) -> Vec<u8> {
    let mut record = command(0x06, epoch, request);
    record.u8(flags).u8(slot).u32(generation);
    record.count(uploads.len());
    for row in uploads {
        record.extend(row);
    }
    record.count(steps.len());
    for row in steps {
        record.extend(row);
    }
    record
}

/// Frames the command records into a batch: header, then `u32 len` and bytes each.
pub fn assemble(records: Vec<Vec<u8>>) -> Vec<u8> {
    let mut batch = Vec::new();
    batch.extend(b"DWG0");
    batch.extend((batch::ABI_VERSION as u16).to_le_bytes());
    batch.extend(0u16.to_le_bytes());
    batch.extend(0u32.to_le_bytes());
    batch.extend((records.len() as u32).to_le_bytes());
    for record in records {
        batch.u32(record.len() as u32).extend(record);
    }
    let total = batch.len() as u32;
    batch[8..12].copy_from_slice(&total.to_le_bytes());
    batch
}

// Facts -----------------------------------------------------------------------
/// One decoded fact record.
#[derive(Debug, Clone)]
pub struct Fact {
    pub kind: u16,
    pub request: u64,
    pub epoch: u32,
    pub payload: Vec<u8>,
}

fn u32_at(bytes: &[u8], at: usize) -> u32 {
    u32::from_le_bytes(bytes[at..at + 4].try_into().expect("u32"))
}

/// Splits a polled byte range into records, proving each is whole.
pub fn parse_facts(bytes: &[u8]) -> Vec<Fact> {
    let mut facts = Vec::new();
    let mut at = 0;
    while at < bytes.len() {
        assert!(
            bytes.len() - at >= batch::FACT_HEADER,
            "a fact header was cut short at {at} of {}",
            bytes.len()
        );
        let payload_len = u32_at(bytes, at + 16) as usize;
        let end = at + batch::FACT_HEADER + payload_len;
        assert!(end <= bytes.len(), "a fact payload was cut short at {at}");
        facts.push(Fact {
            kind: u16::from_le_bytes([bytes[at], bytes[at + 1]]),
            request: u64::from(u32_at(bytes, at + 4)) | u64::from(u32_at(bytes, at + 8)) << 32,
            epoch: u32_at(bytes, at + 12),
            payload: bytes[at + batch::FACT_HEADER..end].to_vec(),
        });
        at = end;
    }
    facts
}

impl Fact {
    /// The `[lo hi]` sequence pair of a submitted or completed fact.
    pub fn sequence(&self) -> u64 {
        u64::from(u32_at(&self.payload, 0)) | u64::from(u32_at(&self.payload, 4)) << 32
    }

    /// The reason code of a text-carrying fact.
    pub fn reason(&self) -> u8 {
        self.payload[0]
    }

    /// The detail of a text-carrying fact: `reason u8, detail_len u16, detail`.
    pub fn detail(&self) -> String {
        let len = u16::from_le_bytes([self.payload[1], self.payload[2]]) as usize;
        String::from_utf8_lossy(&self.payload[3..3 + len]).into_owned()
    }

    /// The detail of a lost fact: `reason u32, detail_len u16, detail`.
    pub fn lost_detail(&self) -> String {
        let len = u16::from_le_bytes([self.payload[4], self.payload[5]]) as usize;
        String::from_utf8_lossy(&self.payload[6..6 + len]).into_owned()
    }

    /// `slot, generation, result` of a presented fact.
    pub fn presented(&self) -> (u8, u32, u8) {
        (self.payload[0], u32_at(&self.payload, 1), self.payload[5])
    }

    /// `format, stride, width, height, offset, bytes` of a readback-ready fact.
    pub fn readback(&self) -> (u8, u32, u32, u32, u64, &[u8]) {
        let len = u32_at(&self.payload, 13) as usize;
        let offset =
            u64::from(u32_at(&self.payload, 17)) | u64::from(u32_at(&self.payload, 21)) << 32;
        (
            self.payload[0],
            u32_at(&self.payload, 1),
            u32_at(&self.payload, 5),
            u32_at(&self.payload, 9),
            offset,
            &self.payload[29..29 + len],
        )
    }
}

/// The capability datum a `ready` fact carries.
#[derive(Clone)]
pub struct Ready {
    pub epoch: u32,
    pub backend: u8,
    pub name: String,
    pub features: [u64; 2],
    pub supported: [u64; 2],
    pub uniform: u32,
    pub storage: u32,
    pub texture: u32,
    pub formats: [(u8, u8); 12],
    pub external: u8,
}

pub fn supports(words: [u64; 2], feature: wgpu::Features) -> bool {
    let [lo, hi] = feature_words(feature);
    words[0] & lo == lo && words[1] & hi == hi
}

/// Parses the `ready` payload: `epoch, backend, name_len, name, features x2, limits,
/// format_count`, rows `format, flags`, then `external`.
pub fn parse_ready(fact: &Fact) -> Ready {
    let p = &fact.payload;
    let name_len = u16::from_le_bytes([p[5], p[6]]) as usize;
    let mut at = 7 + name_len;
    let features = [
        u64::from_le_bytes(p[at..at + 8].try_into().unwrap()),
        u64::from_le_bytes(p[at + 8..at + 16].try_into().unwrap()),
    ];
    at += 16;
    let uniform = u32_at(p, at);
    let storage = u32_at(p, at + 4);
    let texture = u32_at(p, at + 8);
    at += 12;
    let buffer = u64::from(u32_at(p, at)) | u64::from(u32_at(p, at + 4)) << 32;
    at += 8;
    let count = p[at] as usize;
    at += 1;
    let mut formats = [(0u8, 0u8); 12];
    for (slot, row) in formats.iter_mut().zip(p[at..].as_chunks::<2>().0) {
        *slot = (row[0], row[1]);
    }
    assert!(count >= formats.len());
    assert!(buffer > 0);
    let supported = at + count * 2 + 1;
    assert_eq!(p.len(), supported + 16);
    Ready {
        epoch: u32_at(p, 0),
        backend: p[4],
        name: String::from_utf8_lossy(&p[7..7 + name_len]).into_owned(),
        features,
        supported: [
            u64::from_le_bytes(p[supported..supported + 8].try_into().unwrap()),
            u64::from_le_bytes(p[supported + 8..].try_into().unwrap()),
        ],
        uniform,
        storage,
        texture,
        formats,
        external: p[at + count * 2],
    }
}

fn lost(diagnostic: &str) -> bool {
    diagnostic.to_ascii_lowercase().contains("device is lost")
}

/// `open` with the driver tolerance the w0a fix established: a lost parent device at
/// creation is retried on a fresh instance, bounded and logged.
pub fn open_with_retry(words: [u64; 2]) -> u64 {
    let mut descriptor = Vec::new();
    descriptor
        .u32(batch::ABI_VERSION)
        .u32(0)
        .pair(words[0])
        .pair(words[1]);
    assert_eq!(descriptor.len(), batch::OPEN_DESCRIPTOR);
    let mut retries = 0;
    loop {
        let mut ctx = 0u64;
        let rc = unsafe { batch::open(descriptor.as_ptr(), descriptor.len(), &mut ctx) };
        if rc == batch::OK {
            return ctx;
        }
        let diagnostic = batch::error_text();
        if !lost(&diagnostic) || retries == CREATE_RETRIES {
            panic!("open failed ({rc}): {diagnostic} (after {retries} device-lost retries)");
        }
        retries += 1;
        println!(
            "P3U0_NOTE {{\"event\":\"open_device_lost\",\"features\":{words:?},\"retry\":{retries}/{CREATE_RETRIES}}}"
        );
        std::thread::sleep(Duration::from_millis(250 * u64::from(retries)));
    }
}

/// Both ABI v1 feature words.
pub fn feature_words(features: wgpu::Features) -> [u64; 2] {
    batch::feature_words(features)
}

pub fn diagnostic() -> String {
    batch::error_text()
}

/// One `poll_facts` call into `buffer`.
pub fn poll(ctx: u64, buffer: &mut [u8]) -> (i64, usize) {
    let mut written = 0u32;
    let rc = unsafe { batch::poll_facts(ctx, buffer.as_mut_ptr(), buffer.len(), &mut written) };
    (rc, written as usize)
}

/// Drains every pending fact with the short-buffer protocol a caller must use: a record
/// that does not fit is reported by length, so grow the buffer and poll again.
pub fn drain(ctx: u64, buffer: &mut Vec<u8>) -> (Vec<Fact>, usize) {
    let mut facts = Vec::new();
    let mut calls = 0;
    loop {
        calls += 1;
        let (rc, written) = poll(ctx, buffer);
        assert!(rc >= 0, "poll_facts failed ({rc}): {}", batch::error_text());
        facts.extend(parse_facts(&buffer[..written]));
        if rc == 0 {
            return (facts, calls);
        }
        assert!(
            rc as usize > buffer.len() || written > 0,
            "a record that fits the buffer is never reported short"
        );
        if rc as usize > buffer.len() {
            buffer.resize(rc as usize, 0);
        }
    }
}
