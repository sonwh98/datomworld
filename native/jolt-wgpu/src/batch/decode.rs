//! Reader for the U0 batch shape model. `batch.rs` holds the format table.
//!
//! The whole batch is decoded into owned commands before anything is executed. Every
//! read is confined to its enclosing record, bounds are tested before the associated
//! body is inspected, and a failed batch yields no partial result.
use super::*;

pub(crate) const HEADER: usize = 16;

pub(crate) struct Command {
    pub epoch: u32,
    pub request: u64,
    pub kind: Kind,
}

#[derive(Clone, Copy)]
pub(crate) struct BindingDecl {
    pub group: u8,
    pub binding: u8,
    pub kind: u8,
    pub visibility: u8,
    pub sample: u8,
    pub dynamic: bool,
}

#[derive(Clone)]
pub(crate) struct VertexDecl {
    pub stride: u32,
    pub step: u8,
    pub attrs: Vec<(u8, u32, u8)>,
}

pub(crate) enum Upload {
    Buffer {
        id: u64,
        offset: u64,
        data: Vec<u8>,
    },
    Texture {
        id: u64,
        mip: u8,
        origin: [u32; 2],
        extent: [u32; 2],
        bytes_per_row: u32,
        data: Vec<u8>,
    },
}

/// What an op binds under a `[group binding]` slot.
pub(crate) enum Bind {
    Buffer {
        id: u64,
        offset: u64,
        dynamic: u32,
        size: u32,
    },
    Texture {
        id: u64,
        mip: u8,
        mips: u8,
        aspect: u8,
    },
    Sampler {
        mag: u8,
        min: u8,
        mip: u8,
        address: u8,
        kind: u8,
    },
}

pub(crate) struct BindRow {
    pub group: u8,
    pub binding: u8,
    pub bind: Bind,
}

/// One draw of a render step, with its pipeline state and bindings.
pub(crate) struct Op {
    pub program: u64,
    pub vs: String,
    pub fs: String,
    pub compare: u8,
    pub write: u8,
    pub blend: u8,
    pub index_format: u8,
    pub count: u32,
    pub instances: u32,
    pub first: u32,
    pub base_vertex: i32,
    pub first_instance: u32,
    pub binds: Vec<BindRow>,
    pub vertices: Vec<(u8, u64, u64, u32)>,
    pub index: Option<(u64, u64, u32)>,
}

impl Op {
    pub fn indexed(&self) -> bool {
        self.index.is_some()
    }
}

pub(crate) struct ColorTarget {
    pub surface: bool,
    pub id: u64,
    pub mip: u8,
    pub load: u8,
    pub store: u8,
    pub clear: [f32; 4],
}

pub(crate) struct DepthTarget {
    pub id: u64,
    pub load: u8,
    pub store: u8,
    pub clear: f32,
}

/// One ordered render step of a pass: at most one color and one depth target.
pub(crate) struct RenderStep {
    pub color: Option<ColorTarget>,
    pub depth: Option<DepthTarget>,
    pub ops: Vec<Op>,
}

pub(crate) struct Surface {
    pub slot: u8,
    pub action: u8,
    pub generation: u32,
    pub width: u32,
    pub height: u32,
    pub format: u8,
}

pub(crate) struct PutBuffer {
    pub id: u64,
    pub usage: u32,
    pub size: u64,
    pub data: Vec<u8>,
}

pub(crate) struct PutTexture {
    pub id: u64,
    pub format: u8,
    pub width: u32,
    pub height: u32,
    pub mips: u8,
    pub samples: u8,
    pub usage: u32,
    pub bytes_per_row: u32,
    pub data: Vec<u8>,
}

pub(crate) struct Program {
    pub id: u64,
    pub wgsl: String,
    pub bindings: Vec<BindingDecl>,
    pub vertex: Vec<VertexDecl>,
}

pub(crate) struct Pass {
    pub present: bool,
    pub fail_present: bool,
    pub panic: bool,
    pub slot: Option<(u8, u32)>,
    pub uploads: Vec<Upload>,
    pub steps: Vec<RenderStep>,
}

pub(crate) struct Readback {
    /// Source is a buffer rather than a texture or the surface.
    pub buffer: bool,
    pub surface: bool,
    pub slot: u8,
    pub id: u64,
    pub mip: u8,
    pub aspect: u8,
    pub rect: [u32; 4],
    pub offset: u64,
    pub size: u32,
    pub format: u8,
}

pub(crate) enum Kind {
    Surface(Surface),
    PutBuffer(PutBuffer),
    PutTexture(PutTexture),
    Release(u64),
    Program(Program),
    Pass(Pass),
    Readback(Readback),
}

struct Reader<'a> {
    b: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    fn new(b: &'a [u8]) -> Self {
        Self { b, pos: 0 }
    }

    fn take(&mut self, n: usize) -> VResult<&'a [u8]> {
        let end = self
            .pos
            .checked_add(n)
            .ok_or_else(|| Refusal::new(REFUSED, REASON_INVALID, "truncated: length overflow"))?;
        let bytes = self
            .b
            .get(self.pos..end)
            .ok_or_else(|| Refusal::new(REFUSED, REASON_INVALID, "truncated: record ends early"))?;
        self.pos = end;
        Ok(bytes)
    }

    fn u8(&mut self) -> VResult<u8> {
        Ok(self.take(1)?[0])
    }

    fn u32(&mut self) -> VResult<u32> {
        Ok(u32::from_le_bytes(self.take(4)?.try_into().unwrap()))
    }

    fn i32(&mut self) -> VResult<i32> {
        Ok(i32::from_le_bytes(self.take(4)?.try_into().unwrap()))
    }

    /// A checked `[lo hi]` u32 pair.
    fn pair(&mut self) -> VResult<u64> {
        let lo = self.u32()?;
        let hi = self.u32()?;
        Ok(u64::from(hi) << 32 | u64::from(lo))
    }

    fn f32(&mut self) -> VResult<f32> {
        let value = f32::from_bits(self.u32()?);
        if value.is_finite() {
            Ok(value)
        } else {
            malformed("invalid", "non-finite float")
        }
    }

    /// A logical ID: positive and inside the safe-integer domain.
    fn id(&mut self) -> VResult<u64> {
        let id = self.pair()?;
        if valid_id(id) {
            Ok(id)
        } else {
            malformed("invalid", "ID is outside the safe-integer domain")
        }
    }

    /// A closed one-byte enum table.
    fn one_of(&mut self, table: &[u8], name: &str) -> VResult<u8> {
        let value = self.u8()?;
        if table.contains(&value) {
            Ok(value)
        } else {
            malformed("bad-enum", format!("{name} {value}"))
        }
    }

    /// An inclusive range of a one-byte enum table.
    fn within(&mut self, range: std::ops::RangeInclusive<u8>, name: &str) -> VResult<u8> {
        let value = self.u8()?;
        if range.contains(&value) {
            Ok(value)
        } else {
            malformed("bad-enum", format!("{name} {value}"))
        }
    }

    /// A bounded collection length.
    fn count(&mut self, high: u16) -> VResult<usize> {
        let n = u16::from_le_bytes(self.take(2)?.try_into().unwrap());
        if n > high {
            refuse(
                REASON_CAPACITY,
                format!("bounds: {n} exceeds the limit of {high}"),
            )
        } else {
            Ok(usize::from(n))
        }
    }

    /// Short UTF-8 text with a one-byte length, such as an entry point.
    fn name(&mut self) -> VResult<String> {
        let len = self.u8()?;
        String::from_utf8(self.take(usize::from(len))?.to_vec())
            .map_err(|_| Refusal::new(REFUSED, REASON_INVALID, "invalid: name is not UTF-8"))
    }

    fn text(&mut self) -> VResult<String> {
        let len = self.u32()?;
        if len > 1 << 20 {
            return refuse(REASON_CAPACITY, "bounds: text exceeds 1 MiB");
        }
        String::from_utf8(self.take(len as usize)?.to_vec())
            .map_err(|_| Refusal::new(REFUSED, REASON_INVALID, "invalid: text is not UTF-8"))
    }

    fn blob(&mut self, budget: &mut usize) -> VResult<Vec<u8>> {
        let len = self.u32()? as usize;
        *budget += len;
        if *budget > MAX_BLOB_BYTES {
            return refuse(
                REASON_CAPACITY,
                "bounds: blob bytes exceed 32 MiB in one batch",
            );
        }
        Ok(self.take(len)?.to_vec())
    }

    fn done(&self) -> VResult<()> {
        if self.pos == self.b.len() {
            Ok(())
        } else {
            malformed("invalid", "leftover bytes inside a command record")
        }
    }
}

/// Decodes the complete batch, or refuses it without a partial result.
pub(crate) fn decode(batch: &[u8]) -> VResult<Vec<Command>> {
    if batch.len() > MAX_BATCH_BYTES {
        return refuse(REASON_CAPACITY, "bounds: batch exceeds 128 MiB");
    }
    if batch.len() < HEADER {
        return malformed("truncated", "batch is shorter than its 16-byte header");
    }
    if batch[..4] != MAGIC {
        return malformed("bad-header", "magic is not DWG0");
    }
    let version = u16::from_le_bytes([batch[4], batch[5]]);
    if u32::from(version) != ABI_VERSION {
        return Err(Refusal::new(
            BAD_VERSION,
            REASON_INVALID,
            format!("bad-version: batch version {version} is not {ABI_VERSION}"),
        ));
    }
    if batch[6..8] != [0, 0] {
        return malformed("bad-header", "reserved header bytes are nonzero");
    }
    let declared = u32at(batch, 8) as usize;
    if declared < batch.len() {
        return malformed("bad-header", "bytes beyond the declared batch size");
    }
    if declared > batch.len() {
        return malformed("truncated", "declared batch size exceeds the buffer");
    }
    let count = u32at(batch, 12);
    if count > MAX_COMMANDS {
        return refuse(
            REASON_CAPACITY,
            format!("bounds: {count} commands exceeds {MAX_COMMANDS}"),
        );
    }
    let mut reader = Reader::new(&batch[HEADER..]);
    let mut budget = 0;
    let mut commands = Vec::with_capacity(count as usize);
    for _ in 0..count {
        let len = reader.u32()? as usize;
        commands.push(command(reader.take(len)?, &mut budget)?);
    }
    if reader.pos != reader.b.len() {
        return malformed("invalid", "leftover bytes after the last command");
    }
    Ok(commands)
}

fn command(b: &[u8], budget: &mut usize) -> VResult<Command> {
    let mut r = Reader::new(b);
    let tag = r.u8()?;
    let epoch = r.u32()?;
    let request = r.id()?;
    let kind = match tag {
        0x01 => Kind::Surface(Surface {
            slot: r.within(1..=255, "surface slot")?,
            action: r.one_of(&[1, 2], "surface action")?,
            generation: r.u32()?,
            width: r.u32()?,
            height: r.u32()?,
            format: r.within(1..=12, "format")?,
        }),
        0x02 => Kind::PutBuffer(PutBuffer {
            id: r.id()?,
            usage: r.u32()?,
            size: r.pair()?,
            data: r.blob(budget)?,
        }),
        0x03 => Kind::PutTexture(PutTexture {
            id: r.id()?,
            format: r.within(1..=12, "format")?,
            width: r.u32()?,
            height: r.u32()?,
            mips: r.within(1..=32, "mip count")?,
            samples: r.one_of(&[1, 4], "sample count")?,
            usage: r.u32()?,
            bytes_per_row: r.u32()?,
            data: r.blob(budget)?,
        }),
        0x04 => Kind::Release(r.id()?),
        0x05 => Kind::Program(program(&mut r)?),
        0x06 => Kind::Pass(pass(&mut r, budget)?),
        0x07 => Kind::Readback(readback(&mut r)?),
        _ => return malformed("bad-enum", format!("command tag {tag:#04x}")),
    };
    r.done()?;
    Ok(Command {
        epoch,
        request,
        kind,
    })
}

fn program(r: &mut Reader) -> VResult<Program> {
    let id = r.id()?;
    let wgsl = r.text()?;
    if wgsl.is_empty() {
        return malformed("invalid", "program has no WGSL");
    }
    let mut bindings: Vec<BindingDecl> = Vec::new();
    for _ in 0..r.count(64)? {
        let decl = BindingDecl {
            group: r.within(0..=3, "binding group")?,
            binding: r.within(0..=15, "binding index")?,
            kind: r.one_of(&[1, 2, 3, 4, 5], "binding kind")?,
            visibility: r.within(1..=7, "visibility")?,
            sample: r.within(0..=4, "sample type")?,
            dynamic: r.one_of(&[0, 1], "binding flags")? == 1,
        };
        let sample_ok = match decl.kind {
            4 => true,
            5 => (1..=3).contains(&decl.sample),
            _ => decl.sample == 0,
        };
        if !sample_ok || (decl.kind != 1 && decl.dynamic) {
            return malformed(
                "bad-enum",
                "sample type or dynamic flag for this binding kind",
            );
        }
        if bindings
            .iter()
            .any(|d| d.group == decl.group && d.binding == decl.binding)
        {
            return malformed("invalid", "duplicate binding declaration");
        }
        bindings.push(decl);
    }
    let mut vertex = Vec::new();
    for _ in 0..r.count(16)? {
        let stride = r.u32()?;
        let step = r.one_of(&[1, 2], "vertex step mode")?;
        let mut attrs: Vec<(u8, u32, u8)> = Vec::new();
        for _ in 0..r.count(16)? {
            let location = r.within(0..=15, "attribute location")?;
            let offset = r.u32()?;
            let format = r.within(1..=10, "vertex format")?;
            if attrs.iter().any(|a| a.0 == location) {
                return malformed("invalid", "duplicate attribute location");
            }
            attrs.push((location, offset, format));
        }
        vertex.push(VertexDecl {
            stride,
            step,
            attrs,
        });
    }
    Ok(Program {
        id,
        wgsl,
        bindings,
        vertex,
    })
}

fn pass(r: &mut Reader, budget: &mut usize) -> VResult<Pass> {
    let flags = r.one_of(&[0, 1, 0x40, 0x41, 0x80, 0x81], "pass flags")?;
    let slot = r.u8()?;
    let generation = r.u32()?;
    let slot = if slot == 0 {
        if generation != 0 {
            return malformed("invalid", "surface generation without a slot");
        }
        None
    } else {
        Some((slot, generation))
    };
    let mut uploads = Vec::new();
    for _ in 0..r.count(64)? {
        let kind = r.one_of(&[1, 2], "upload kind")?;
        let id = r.id()?;
        uploads.push(match kind {
            1 => Upload::Buffer {
                id,
                offset: r.pair()?,
                data: r.blob(budget)?,
            },
            _ => Upload::Texture {
                id,
                mip: r.u8()?,
                origin: [r.u32()?, r.u32()?],
                extent: [r.u32()?, r.u32()?],
                bytes_per_row: r.u32()?,
                data: r.blob(budget)?,
            },
        });
    }
    let mut steps = Vec::new();
    for _ in 0..r.count(64)? {
        steps.push(step(r)?);
    }
    Ok(Pass {
        present: flags & 1 != 0,
        fail_present: flags & 0x40 != 0,
        panic: flags & 0x80 != 0,
        slot,
        uploads,
        steps,
    })
}

fn step(r: &mut Reader) -> VResult<RenderStep> {
    let color = if r.one_of(&[0, 1], "color target presence")? == 1 {
        let surface = r.one_of(&[0, 1], "color target")? == 0;
        let raw_id = r.pair()?;
        let mip = r.u8()?;
        let load = r.one_of(&[0, 1], "load op")?;
        let store = r.one_of(&[1, 2], "store op")?;
        let clear = [r.f32()?, r.f32()?, r.f32()?, r.f32()?];
        // The surface is the pass's slot: a surface target names no resource.
        let id = if surface {
            if raw_id != 0 {
                return malformed("invalid", "a surface color target names no resource");
            }
            0
        } else {
            if !valid_id(raw_id) {
                return malformed("invalid", "ID is outside the safe-integer domain");
            }
            raw_id
        };
        Some(ColorTarget {
            surface,
            id,
            mip,
            load,
            store,
            clear,
        })
    } else {
        None
    };
    let depth = if r.one_of(&[0, 1], "depth target presence")? == 1 {
        Some(DepthTarget {
            id: r.id()?,
            load: r.one_of(&[0, 1], "load op")?,
            store: r.one_of(&[1, 2], "store op")?,
            clear: r.f32()?,
        })
    } else {
        None
    };
    let mut ops = Vec::new();
    for _ in 0..r.count(256)? {
        ops.push(op(r)?);
    }
    Ok(RenderStep { color, depth, ops })
}

fn op(r: &mut Reader) -> VResult<Op> {
    let program = r.id()?;
    let vs = r.name()?;
    let fs = r.name()?;
    let compare = r.one_of(&[0, 1, 2, 3, 4, 5, 6, 7], "depth compare")?;
    let write = r.one_of(&[0, 1], "depth write")?;
    let blend = r.one_of(&[0, 1, 2], "blend mode")?;
    let binds = r.count(64)?;
    let vertices = r.count(16)?;
    let index_format = r.one_of(&[0, 2, 4], "index format")?;
    let count = r.u32()?;
    let instances = r.u32()?;
    let first = r.u32()?;
    let base_vertex = r.i32()?;
    let first_instance = r.u32()?;
    if instances == 0 {
        return malformed("invalid", "a draw needs at least one instance");
    }
    let mut rows = Vec::with_capacity(binds);
    for _ in 0..binds {
        rows.push(bind(r)?);
    }
    let mut slots = Vec::with_capacity(vertices);
    for _ in 0..vertices {
        let slot = r.within(0..=15, "vertex buffer slot")?;
        let id = r.id()?;
        let offset = r.pair()?;
        let size = r.u32()?;
        slots.push((slot, id, offset, size));
    }
    let index = if index_format == 0 {
        None
    } else {
        Some((r.id()?, r.pair()?, r.u32()?))
    };
    Ok(Op {
        program,
        vs,
        fs,
        compare,
        write,
        blend,
        index_format,
        count,
        instances,
        first,
        base_vertex,
        first_instance,
        binds: rows,
        vertices: slots,
        index,
    })
}

fn bind(r: &mut Reader) -> VResult<BindRow> {
    let group = r.within(0..=3, "binding group")?;
    let binding = r.within(0..=15, "binding index")?;
    let bind = match r.one_of(&[1, 2, 3], "bind kind")? {
        1 => Bind::Buffer {
            id: r.id()?,
            offset: r.pair()?,
            dynamic: r.u32()?,
            size: r.u32()?,
        },
        2 => Bind::Texture {
            id: r.id()?,
            mip: r.u8()?,
            mips: r.u8()?,
            aspect: r.one_of(&[0, 1, 2], "aspect")?,
        },
        _ => Bind::Sampler {
            mag: r.one_of(&[0, 1], "filter")?,
            min: r.one_of(&[0, 1], "filter")?,
            mip: r.one_of(&[0, 1], "filter")?,
            address: r.one_of(&[0, 1, 2], "address mode")?,
            kind: r.one_of(&[1, 2], "sampler kind")?,
        },
    };
    Ok(BindRow {
        group,
        binding,
        bind,
    })
}

fn readback(r: &mut Reader) -> VResult<Readback> {
    let source = r.one_of(&[0, 1, 2], "readback source")?;
    let slot = r.u8()?;
    let raw_id = r.pair()?;
    let mip = r.u8()?;
    let aspect = r.one_of(&[0, 1, 2], "aspect")?;
    let rect = [r.u32()?, r.u32()?, r.u32()?, r.u32()?];
    let offset = r.pair()?;
    let size = r.u32()?;
    // A texture or surface readback declares the source texel format; a buffer's is 0.
    let format = r.u8()?;
    let id = if source == 0 {
        if slot == 0 || raw_id != 0 {
            return malformed(
                "invalid",
                "a surface readback names its slot and no resource",
            );
        }
        0
    } else {
        if slot != 0 || !valid_id(raw_id) {
            return malformed(
                "invalid",
                "a resource readback names its resource and no slot",
            );
        }
        raw_id
    };
    // A texture or surface readback declares the source texel format; a buffer's is 0.
    if source == 2 {
        if format != 0 {
            return malformed("invalid", "a buffer readback declares no texel format");
        }
    } else if !(1..=12).contains(&format) {
        return malformed("bad-enum", format!("format {format}"));
    }
    Ok(Readback {
        buffer: source == 2,
        surface: source == 0,
        slot,
        id,
        mip,
        aspect,
        rect,
        offset,
        size,
        format,
    })
}
