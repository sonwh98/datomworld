//! Translate U1 records to native object operations. The portable boundary has
//! already resolved revisions and backing lifetimes before encoding these records.
use super::decode::*;
use super::*;
use jolt_wgpu_codec::{Record, Value};

#[derive(Default)]
pub(super) struct Names {
    ids: HashMap<(bool, String), u64>,
    next: u64,
}

impl Names {
    fn id(&mut self, program: bool, value: &Value<'_>) -> VResult<u64> {
        let key = (program, format!("{value:?}"));
        if let Some(id) = self.ids.get(&key) {
            return Ok(*id);
        }
        if self.ids.len() >= 8192 || key.1.len() > 4096 {
            return refuse(REASON_CAPACITY, "native object name budget exceeded");
        }
        self.next = self.next.checked_add(1).ok_or_else(|| {
            Refusal::new(CAPACITY, REASON_CAPACITY, "native object IDs exhausted")
        })?;
        self.ids.insert(key, self.next);
        Ok(self.next)
    }

    pub(super) fn reap(&mut self, objects: &HashMap<u64, Resource>) {
        self.ids.retain(|_, id| objects.contains_key(id));
    }
}

fn invalid() -> Refusal {
    Refusal::new(REFUSED, REASON_INVALID, "invalid native command field")
}

fn unsupported<T>(detail: &str) -> VResult<T> {
    refuse(REASON_UNSUPPORTED, detail)
}

const W: &str = "dao.nao.wgpu/";

trait Fields<'a> {
    fn field(&self, name: &str) -> &Value<'a>;
    fn w(&self, name: &str) -> &Value<'a>;
    fn uint(&self, name: &str, fallback: u32) -> VResult<u32>;
}

impl<'a> Fields<'a> for Record<'a> {
    fn field(&self, name: &str) -> &Value<'a> {
        self.get(name).unwrap_or(&Value::Null)
    }

    fn w(&self, name: &str) -> &Value<'a> {
        self.field(&format!("{W}{name}"))
    }

    fn uint(&self, name: &str, fallback: u32) -> VResult<u32> {
        match self.field(name) {
            Value::Null => Ok(fallback),
            value => value.u32(),
        }
    }
}

trait Wire<'a> {
    fn u32(&self) -> VResult<u32>;
    fn wide(&self) -> VResult<u64>;
    fn narrow(&self) -> VResult<u8>;
    fn kw(&self) -> VResult<&'a str>;
    fn text(&self) -> VResult<&'a str>;
    fn record(&self) -> VResult<&Record<'a>>;
    fn seq(&self) -> VResult<&[Value<'a>]>;
    fn dict(&self) -> VResult<&[(Value<'a>, Value<'a>)]>;
    fn blob(&self) -> VResult<&'a [u8]>;
    fn f32(&self) -> VResult<f32>;
}

impl<'a> Wire<'a> for Value<'a> {
    fn u32(&self) -> VResult<u32> {
        match self {
            Value::Unsigned(n) => Ok(*n),
            _ => Err(invalid()),
        }
    }
    fn wide(&self) -> VResult<u64> {
        match self {
            Value::Null => Ok(0),
            Value::Pair { lo, hi } => Ok(u64::from(*lo) | u64::from(*hi) << 32),
            _ => self.u32().map(u64::from),
        }
    }
    fn narrow(&self) -> VResult<u8> {
        self.u32()?.try_into().map_err(|_| invalid())
    }
    fn kw(&self) -> VResult<&'a str> {
        match self {
            Value::Keyword(_, name) => Ok(name),
            _ => Err(invalid()),
        }
    }
    fn text(&self) -> VResult<&'a str> {
        match self {
            Value::Text(s) => Ok(s),
            _ => Err(invalid()),
        }
    }
    fn record(&self) -> VResult<&Record<'a>> {
        match self {
            Value::Record(r) => Ok(r),
            _ => Err(invalid()),
        }
    }
    fn seq(&self) -> VResult<&[Value<'a>]> {
        match self {
            Value::Sequence(s) | Value::Set(s) => Ok(s),
            _ => Err(invalid()),
        }
    }
    fn dict(&self) -> VResult<&[(Value<'a>, Value<'a>)]> {
        match self {
            Value::Dictionary(s) => Ok(s),
            Value::Null => Ok(&[]),
            _ => Err(invalid()),
        }
    }
    fn blob(&self) -> VResult<&'a [u8]> {
        match self {
            Value::Blob(b) => Ok(b),
            Value::Null => Ok(&[]),
            _ => Err(invalid()),
        }
    }
    fn f32(&self) -> VResult<f32> {
        match self {
            Value::Float(f) => Ok(*f as f32),
            _ => Err(invalid()),
        }
    }
}

fn yes(value: &Value<'_>) -> bool {
    matches!(value, Value::Bool(true))
}

fn ordinal(value: &Value<'_>, table: &[&str]) -> VResult<u8> {
    let token = value.kw()?;
    table
        .iter()
        .position(|entry| *entry == token)
        .map(|index| index as u8)
        .ok_or_else(invalid)
}

fn format(value: &Value<'_>) -> VResult<u8> {
    Ok(match value.kw()? {
        "rgba8unorm" => 1,
        "bgra8unorm" => 2,
        "rgba16float" => 3,
        "depth24plus-stencil8" => 6,
        "r8unorm" => 7,
        "rg8unorm" => 8,
        "r16uint" => 9,
        "r32uint" => 10,
        "depth32float" => 11,
        "rgba8unorm-srgb" => 13,
        "bgra8unorm-srgb" => 14,
        "bc1-rgba-unorm" => 15,
        "bc3-rgba-unorm" => 16,
        _ => return Err(invalid()),
    })
}

fn bits(value: &Value<'_>, table: &[&str]) -> VResult<u32> {
    value.seq()?.iter().try_fold(
        0,
        |result, entry| Ok(result | (1 << ordinal(entry, table)?)),
    )
}

fn dimensions<const N: usize>(value: &Value<'_>) -> VResult<[u32; N]> {
    let values: &[_; N] = value.seq()?.try_into().map_err(|_| invalid())?;
    let mut out = [0; N];
    for (out, value) in out.iter_mut().zip(values) {
        *out = value.u32()?;
    }
    Ok(out)
}

fn slot_index(value: &Value<'_>) -> VResult<u8> {
    match value {
        Value::Keyword(Some("dao.nao.wgpu.native-slot"), name) => name
            .parse::<u8>()
            .ok()
            .filter(|n| *n != 0)
            .ok_or_else(invalid),
        _ => unsupported("surface slots must be attached through their host slot number"),
    }
}

fn aspect_code(value: &Value<'_>) -> VResult<u8> {
    if matches!(value, Value::Null) {
        Ok(0)
    } else {
        ordinal(value, &["all", "depth-only", "stencil-only"])
    }
}

pub(super) fn commands(c: &mut Context, bytes: &[u8]) -> VResult<Vec<Command>> {
    let records = jolt_wgpu_codec::decode(bytes).map_err(|err| {
        let code = if err == jolt_wgpu_codec::Refusal::BadVersion {
            BAD_VERSION
        } else {
            REFUSED
        };
        Refusal::new(code, REASON_INVALID, format!("flat codec: {err:?}"))
    })?;
    records
        .iter()
        .map(|r| {
            let epoch = r.w("epoch").u32()?;
            let request = r.w("request").wide()?;
            let names = &mut c.names;
            let kind = match r.w("op").kw()? {
                "resource" => resource_command(names, r)?,
                "program" => Kind::Program(program(names, r)?),
                "pass" => Kind::Pass(pass(names, r)?),
                "surface" => {
                    let detach = r.w("action").kw()? == "detach";
                    let [width, height] = if detach {
                        [0, 0]
                    } else {
                        dimensions(r.w("extent"))?
                    };
                    Kind::Surface(Surface {
                        premultiplied: !detach && r.w("alpha").kw()? == "premultiplied",
                        slot: slot_index(r.w("slot"))?,
                        action: if detach { 2 } else { 1 },
                        generation: r.w("generation").u32()?,
                        width,
                        height,
                        format: if detach { 0 } else { format(r.w("format"))? },
                    })
                }
                "readback" => {
                    let source = r.w("source").record()?;
                    let buffer = matches!(r.w("format"), Value::Null);
                    Kind::Readback(Readback {
                        buffer,
                        surface: false,
                        slot: 0,
                        id: names.id(false, source.field("resource"))?,
                        mip: source.uint("mip", 0)?.try_into().map_err(|_| invalid())?,
                        aspect: aspect_code(source.field("aspect"))?,
                        layer: source.uint("layer", 0)?,
                        rect: if buffer {
                            [0; 4]
                        } else {
                            dimensions(source.field("rect"))?
                        },
                        offset: source.field("offset").wide()?,
                        size: source
                            .field("size")
                            .wide()?
                            .try_into()
                            .map_err(|_| invalid())?,
                        format: if buffer { 0 } else { format(r.w("format"))? },
                    })
                }
                _ => return Err(invalid()),
            };
            if request == 0 && !matches!(kind, Kind::Release(_)) {
                return Err(invalid());
            }
            Ok(Command {
                epoch,
                request,
                kind,
            })
        })
        .collect()
}

fn resource_command(names: &mut Names, r: &Record<'_>) -> VResult<Kind> {
    let id = names.id(false, r.w("id"))?;
    match (r.w("action").kw()?, r.w("kind").kw().unwrap_or("")) {
        ("release", _) => Ok(Kind::Release(id)),
        ("patch", "buffer") => Ok(Kind::Upload(Upload::Buffer {
            id,
            offset: r.w("offset").wide()?,
            data: r.w("data").blob()?.to_vec(),
        })),
        ("patch", "texture") => Ok(Kind::Upload(image_upload(
            id,
            r.w("mip").narrow()?,
            r.w("origin"),
            r.w("extent"),
            r.w("layout"),
            r.w("aspect"),
            r.w("data"),
        )?)),
        ("put", "buffer") => Ok(Kind::PutBuffer(PutBuffer {
            id,
            size: r.w("size").wide()?,
            data: r.w("data").blob()?.to_vec(),
            usage: bits(
                r.w("usage"),
                &[
                    "copy-src", "copy-dst", "index", "vertex", "uniform", "storage", "map-read",
                ],
            )?,
        })),
        ("put", "texture") => {
            let [width, height, layers] = dimensions(r.w("extent"))?;
            let (bytes_per_row, rows_per_image, data) = image_data(r.w("layout"), r.w("data"))?;
            let view_formats = match r.w("view-formats") {
                Value::Null => Vec::new(),
                value => value
                    .seq()?
                    .iter()
                    .map(|v| format_of(format(v)?))
                    .collect::<VResult<_>>()?,
            };
            Ok(Kind::PutTexture(PutTexture {
                id,
                width,
                height,
                layers,
                view_formats,
                rows_per_image,
                format: format(r.w("format"))?,
                mips: r.w("mips").narrow()?,
                samples: r.w("samples").narrow()?,
                usage: bits(
                    r.w("usage"),
                    &[
                        "copy-src",
                        "copy-dst",
                        "sampled",
                        "storage-binding",
                        "render-attachment",
                    ],
                )?,
                bytes_per_row,
                data,
            }))
        }
        ("put", "import") => unsupported("external import requires a native provider"),
        _ => Err(invalid()),
    }
}

fn image_data(layout: &Value<'_>, data: &Value<'_>) -> VResult<(u32, u32, Vec<u8>)> {
    let bytes = data.blob()?;
    if bytes.is_empty() {
        return Ok((0, 0, Vec::new()));
    }
    let layout = layout.record()?;
    let offset = usize::try_from(layout.field("offset").wide()?).map_err(|_| invalid())?;
    Ok((
        layout.field("bytes-per-row").u32()?,
        layout.field("rows-per-image").u32()?,
        bytes.get(offset..).ok_or_else(invalid)?.to_vec(),
    ))
}

fn image_upload(
    id: u64,
    mip: u8,
    origin: &Value<'_>,
    extent: &Value<'_>,
    layout: &Value<'_>,
    aspect: &Value<'_>,
    data: &Value<'_>,
) -> VResult<Upload> {
    let origin = if matches!(origin, Value::Null) {
        [0; 3]
    } else {
        dimensions(origin)?
    };
    let extent = dimensions(extent)?;
    let (bytes_per_row, rows_per_image, data) = image_data(layout, data)?;
    Ok(Upload::Image {
        id,
        mip,
        origin,
        extent,
        bytes_per_row,
        rows_per_image,
        aspect: execute::aspect(aspect_code(aspect)?)?,
        data,
    })
}

fn program(names: &mut Names, r: &Record<'_>) -> VResult<Program> {
    let bindings = r
        .w("bindings")
        .seq()?
        .iter()
        .map(|value| {
            let [slot, kind, visibility, options] = value.seq()? else {
                return Err(invalid());
            };
            let [group, binding] = dimensions::<2>(slot)?;
            let options = options.record()?;
            use wgpu::{BindingType as B, BufferBindingType as Buffer, TextureSampleType as T};
            let dynamic = yes(options.field("dynamic?"));
            let buffer = |ty| -> VResult<_> {
                Ok(B::Buffer {
                    ty,
                    has_dynamic_offset: dynamic,
                    min_binding_size: wgpu::BufferSize::new(options.field("min-size").wide()?),
                })
            };
            let view = || -> VResult<_> { dimension(options.field("dim"))?.ok_or_else(invalid) };
            let (kind, native_type) = match kind.kw()? {
                "uniform" => (1, buffer(Buffer::Uniform)?),
                "storage" => (2, buffer(Buffer::Storage { read_only: false })?),
                "read-only-storage" => (3, buffer(Buffer::Storage { read_only: true })?),
                "texture" => {
                    let sample_type = match options.field("sample").kw()? {
                        "float" => T::Float { filterable: true },
                        "unfilterable-float" => T::Float { filterable: false },
                        "depth" => T::Depth,
                        "sint" => T::Sint,
                        "uint" => T::Uint,
                        _ => return Err(invalid()),
                    };
                    (
                        4,
                        B::Texture {
                            sample_type,
                            view_dimension: view()?,
                            multisampled: yes(options.field("multisampled?")),
                        },
                    )
                }
                "sampler" => {
                    use wgpu::SamplerBindingType as S;
                    let ty = [S::Filtering, S::NonFiltering, S::Comparison][ordinal(
                        options.field("kind"),
                        &["filtering", "non-filtering", "comparison"],
                    )?
                        as usize];
                    (5, B::Sampler(ty))
                }
                "storage-texture" => {
                    use wgpu::StorageTextureAccess as A;
                    let access = [A::WriteOnly, A::ReadOnly, A::ReadWrite][ordinal(
                        options.field("access"),
                        &["write-only", "read-only", "read-write"],
                    )?
                        as usize];
                    (
                        6,
                        B::StorageTexture {
                            access,
                            format: format_of(format(options.field("format"))?)?,
                            view_dimension: view()?,
                        },
                    )
                }
                "external" => return unsupported("EXTERNAL_TEXTURE requires a native provider"),
                _ => return Err(invalid()),
            };
            Ok(BindingDecl {
                group: group.try_into().map_err(|_| invalid())?,
                binding: binding.try_into().map_err(|_| invalid())?,
                kind,
                sample: 0,
                visibility: bits(visibility, &["vertex", "fragment", "compute"])? as u8,
                dynamic,
                native_type: Some(native_type),
            })
        })
        .collect::<VResult<_>>()?;
    let vertex = r
        .w("vertex")
        .seq()?
        .iter()
        .map(|value| {
            let v = value.record()?;
            let attrs = v
                .field("attrs")
                .seq()?
                .iter()
                .map(|a| {
                    let [loc, offset, fmt] = a.seq()? else {
                        return Err(invalid());
                    };
                    Ok((
                        loc.narrow()?,
                        offset.u32()?,
                        ordinal(
                            fmt,
                            &[
                                "float32",
                                "float32x2",
                                "float32x3",
                                "float32x4",
                                "uint32",
                                "uint32x2",
                                "uint32x4",
                                "unorm8x4",
                                "uint16x4",
                                "sint32",
                            ],
                        )? + 1,
                    ))
                })
                .collect::<VResult<_>>()?;
            Ok(VertexDecl {
                stride: v.field("stride").u32()?,
                step: ordinal(v.field("step"), &["vertex", "instance"])? + 1,
                attrs,
            })
        })
        .collect::<VResult<_>>()?;
    Ok(Program {
        id: names.id(true, r.w("id"))?,
        wgsl: r.w("wgsl").text()?.into(),
        bindings,
        vertex,
    })
}

fn pass(names: &mut Names, r: &Record<'_>) -> VResult<Pass> {
    let slot = match r.w("surface") {
        Value::Null => None,
        v => {
            let v = v.record()?;
            Some((slot_index(v.field("slot"))?, v.field("generation").u32()?))
        }
    };
    let uploads = r
        .w("uploads")
        .seq()?
        .iter()
        .map(|value| {
            let v = value.record()?;
            let id = names.id(false, v.field("resource"))?;
            if matches!(v.field("layout"), Value::Null) {
                Ok(Upload::Buffer {
                    id,
                    offset: v.field("offset").wide()?,
                    data: v.field("data").blob()?.to_vec(),
                })
            } else {
                image_upload(
                    id,
                    v.uint("mip", 0)?.try_into().map_err(|_| invalid())?,
                    v.field("origin"),
                    v.field("extent"),
                    v.field("layout"),
                    v.field("aspect"),
                    v.field("data"),
                )
            }
        })
        .collect::<VResult<_>>()?;
    let steps = r
        .w("steps")
        .seq()?
        .iter()
        .map(|step| {
            let s = step.record()?;
            match s.field("kind").kw()? {
                "render" => Ok(Step::Render(render(names, s)?)),
                "copy" => Ok(Step::Copy(copy(names, s)?)),
                "compute" => Ok(Step::Compute(compute(names, s)?)),
                _ => Err(invalid()),
            }
        })
        .collect::<VResult<_>>()?;
    Ok(Pass {
        present: yes(r.w("present?")),
        fail_present: false,
        panic: false,
        slot,
        uploads,
        steps,
    })
}

fn load(value: &Value<'_>) -> VResult<u8> {
    ordinal(value, &["load", "clear"])
}

fn store(value: &Value<'_>) -> VResult<u8> {
    Ok(ordinal(value, &["store", "discard"])? + 1)
}

fn comparison(value: &Value<'_>) -> VResult<u8> {
    match value {
        Value::Null => Ok(0),
        _ => ordinal(
            value,
            &[
                "always",
                "less",
                "less-equal",
                "greater",
                "greater-equal",
                "equal",
                "not-equal",
                "never",
            ],
        ),
    }
}

fn target(names: &mut Names, value: &Value<'_>) -> VResult<Target> {
    match value {
        Value::Keyword(..) => Ok(Target::Surface),
        value => {
            let r = value.record()?;
            Ok(Target::Texture(
                names.id(false, r.field("resource"))?,
                view(r)?,
            ))
        }
    }
}

fn dimension(value: &Value<'_>) -> VResult<Option<wgpu::TextureViewDimension>> {
    if matches!(value, Value::Null) {
        return Ok(None);
    }
    Ok(Some(
        [
            wgpu::TextureViewDimension::D2,
            wgpu::TextureViewDimension::D2Array,
            wgpu::TextureViewDimension::Cube,
            wgpu::TextureViewDimension::CubeArray,
        ][ordinal(value, &["2d", "2d-array", "cube", "cube-array"])? as usize],
    ))
}

fn view(r: &Record<'_>) -> VResult<View> {
    Ok(View {
        mip: r.uint("mip", 0)?,
        mips: r.uint("mips", 1)?,
        layer: r.uint("layer", 0)?,
        layers: r.uint("layers", 1)?,
        format: match r.field("format") {
            Value::Null => None,
            value => Some(format_of(format(value)?)?),
        },
        dimension: dimension(r.field("dimension"))?,
        aspect: execute::aspect(aspect_code(r.field("aspect"))?)?,
    })
}

fn floats<const N: usize>(value: &Value<'_>) -> VResult<Option<[f32; N]>> {
    if matches!(value, Value::Null) {
        return Ok(None);
    }
    let mut out = [0.0; N];
    let values: &[_; N] = value.seq()?.try_into().map_err(|_| invalid())?;
    for (out, value) in out.iter_mut().zip(values) {
        *out = value.f32()?;
    }
    Ok(Some(out))
}

fn render(names: &mut Names, s: &Record<'_>) -> VResult<RenderStep> {
    let colors = s
        .field("colors")
        .seq()?
        .iter()
        .map(|value| {
            let r = value.record()?;
            Ok(ColorTarget {
                target: target(names, r.field("target"))?,
                resolve: match r.field("resolve") {
                    Value::Null => None,
                    value => Some(target(names, value)?),
                },
                ops: wgpu::Operations {
                    load: execute::load_color(
                        load(r.field("load"))?,
                        floats(r.field("clear"))?.unwrap_or_default(),
                    )?,
                    store: execute::store_op(store(r.field("store"))?)?,
                },
            })
        })
        .collect::<VResult<_>>()?;
    let depth = match s.field("depth-stencil") {
        Value::Null => None,
        v => {
            let v = v.record()?;
            let target = v.field("target").record()?;
            let depth_ops = if yes(v.field("depth-read-only?"))
                || matches!(v.field("depth-load"), Value::Null)
            {
                None
            } else {
                let clear = match v.field("depth-clear") {
                    Value::Null => 0.0,
                    x => x.f32()?,
                };
                Some(wgpu::Operations {
                    load: execute::load_depth(load(v.field("depth-load"))?, clear)?,
                    store: execute::store_op(store(v.field("depth-store"))?)?,
                })
            };
            let stencil_ops = if yes(v.field("stencil-read-only?"))
                || matches!(v.field("stencil-load"), Value::Null)
            {
                None
            } else {
                let load = if v.field("stencil-load").kw()? == "clear" {
                    wgpu::LoadOp::Clear(v.uint("stencil-clear", 0)?)
                } else {
                    wgpu::LoadOp::Load
                };
                Some(wgpu::Operations {
                    load,
                    store: execute::store_op(store(v.field("stencil-store"))?)?,
                })
            };
            Some(DepthTarget {
                id: names.id(false, target.field("resource"))?,
                view: view(target)?,
                depth_ops,
                stencil_ops,
                legacy_stencil_clear: false,
            })
        }
    };
    let ops = s
        .field("ops")
        .seq()?
        .iter()
        .map(|v| draw(names, v.record()?))
        .collect::<VResult<_>>()?;
    Ok(RenderStep { colors, depth, ops })
}

fn blend_part(v: &Record<'_>) -> VResult<wgpu::BlendComponent> {
    use wgpu::{BlendFactor as B, BlendOperation as O};
    let factor = |value| -> VResult<_> {
        Ok([
            B::Zero,
            B::One,
            B::Src,
            B::OneMinusSrc,
            B::SrcAlpha,
            B::OneMinusSrcAlpha,
            B::Dst,
            B::OneMinusDst,
            B::DstAlpha,
            B::OneMinusDstAlpha,
            B::SrcAlphaSaturated,
        ][ordinal(
            value,
            &[
                "zero",
                "one",
                "src",
                "one-minus-src",
                "src-alpha",
                "one-minus-src-alpha",
                "dst",
                "one-minus-dst",
                "dst-alpha",
                "one-minus-dst-alpha",
                "src-alpha-saturated",
            ],
        )? as usize])
    };
    Ok(wgpu::BlendComponent {
        operation: [O::Add, O::Subtract, O::ReverseSubtract, O::Min, O::Max][ordinal(
            v.field("operation"),
            &["add", "subtract", "reverse-subtract", "min", "max"],
        )? as usize],
        src_factor: factor(v.field("src-factor"))?,
        dst_factor: factor(v.field("dst-factor"))?,
    })
}

fn stencil_face(value: &Value<'_>) -> VResult<wgpu::StencilFaceState> {
    use wgpu::StencilOperation as O;
    if matches!(value, Value::Null) {
        return Ok(wgpu::StencilFaceState::IGNORE);
    }
    let v = value.record()?;
    let op = |name| -> VResult<_> {
        Ok([
            O::Keep,
            O::Zero,
            O::Replace,
            O::Invert,
            O::IncrementClamp,
            O::DecrementClamp,
            O::IncrementWrap,
            O::DecrementWrap,
        ][ordinal(
            v.field(name),
            &[
                "keep",
                "zero",
                "replace",
                "invert",
                "increment-clamp",
                "decrement-clamp",
                "increment-wrap",
                "decrement-wrap",
            ],
        )? as usize])
    };
    Ok(wgpu::StencilFaceState {
        compare: compare_function(comparison(v.field("compare"))?)?,
        fail_op: op("fail")?,
        depth_fail_op: op("depth-fail")?,
        pass_op: op("pass")?,
    })
}

fn render_state(r: &Record<'_>) -> VResult<RenderState> {
    use wgpu::{Face, FrontFace, PrimitiveTopology as T};
    let mut state = RenderState {
        primitive: wgpu::PrimitiveState::default(),
        colors: None,
        depth: None,
        multisample: wgpu::MultisampleState::default(),
        viewport: floats(r.field("viewport"))?,
        scissor: match r.field("scissor") {
            Value::Null => None,
            value => Some(dimensions(value)?),
        },
        blend_constant: floats(r.field("blend-constant"))?.map(|[r, g, b, a]: [f32; 4]| {
            wgpu::Color {
                r: r.into(),
                g: g.into(),
                b: b.into(),
                a: a.into(),
            }
        }),
        stencil_reference: r.w("stencil-reference").u32()?,
        constants: constants(r)?,
    };
    let Value::Record(v) = r.field("state") else {
        return Ok(state);
    };
    state.primitive = wgpu::PrimitiveState {
        topology: match v.field("topology").kw().unwrap_or("triangle-list") {
            "point-list" => T::PointList,
            "line-list" => T::LineList,
            "line-strip" => T::LineStrip,
            "triangle-list" => T::TriangleList,
            "triangle-strip" => T::TriangleStrip,
            _ => return Err(invalid()),
        },
        cull_mode: match v.field("cull").kw().unwrap_or("none") {
            "none" => None,
            "front" => Some(Face::Front),
            "back" => Some(Face::Back),
            _ => return Err(invalid()),
        },
        front_face: if matches!(v.field("front-face").kw(), Ok("cw")) {
            FrontFace::Cw
        } else {
            FrontFace::Ccw
        },
        strip_index_format: match v.field("strip-index-format") {
            Value::Null => None,
            value => Some(if value.kw()? == "uint16" {
                wgpu::IndexFormat::Uint16
            } else {
                wgpu::IndexFormat::Uint32
            }),
        },
        ..Default::default()
    };
    if let Value::Sequence(targets) = v.field("targets") {
        state.colors = Some(
            targets
                .iter()
                .map(|t| {
                    let t = t.record()?;
                    Ok(Some(wgpu::ColorTargetState {
                        format: format_of(format(t.field("format"))?)?,
                        write_mask: match t.field("write-mask") {
                            Value::Null => wgpu::ColorWrites::ALL,
                            v => wgpu::ColorWrites::from_bits_truncate(bits(
                                v,
                                &["red", "green", "blue", "alpha"],
                            )?),
                        },
                        blend: match t.field("blend") {
                            Value::Null => None,
                            b => {
                                let b = b.record()?;
                                Some(wgpu::BlendState {
                                    color: blend_part(b.field("color").record()?)?,
                                    alpha: blend_part(b.field("alpha").record()?)?,
                                })
                            }
                        },
                    }))
                })
                .collect::<VResult<_>>()?,
        );
    }
    if let Value::Record(d) = v.field("depth-stencil") {
        let float = |name| match d.field(name) {
            Value::Null => Ok(0.0),
            v => v.f32(),
        };
        let constant = float("bias")?;
        if constant.fract() != 0.0 || !(-2147483648.0..2147483648.0).contains(&constant) {
            return unsupported("native depth bias requires an exact i32");
        }
        state.depth = Some(wgpu::DepthStencilState {
            format: format_of(format(d.field("format"))?)?,
            depth_write_enabled: Some(yes(d.field("write?"))),
            depth_compare: Some(compare_function(comparison(d.field("compare"))?)?),
            stencil: wgpu::StencilState {
                front: stencil_face(d.field("stencil-front"))?,
                back: stencil_face(d.field("stencil-back"))?,
                read_mask: d.uint("stencil-read-mask", u32::MAX)?,
                write_mask: d.uint("stencil-write-mask", u32::MAX)?,
            },
            bias: wgpu::DepthBiasState {
                constant: constant as i32,
                slope_scale: float("bias-slope-scale")?,
                clamp: float("bias-clamp")?,
            },
        });
    }
    if let Value::Record(m) = v.field("multisample") {
        state.multisample = wgpu::MultisampleState {
            count: m.field("count").u32()?,
            mask: u64::from(m.uint("mask", u32::MAX)?),
            alpha_to_coverage_enabled: yes(m.field("alpha-to-coverage?")),
        };
    }
    Ok(state)
}

fn binding_rows(names: &mut Names, r: &Record<'_>) -> VResult<Vec<BindRow>> {
    r.field("bind")
        .dict()?
        .iter()
        .map(|(slot, value)| {
            let [group, binding] = dimensions::<2>(slot)?;
            let v = value.record()?;
            let bind = if let Value::Record(s) = v.field("sampler") {
                let tap = |name| -> VResult<_> {
                    Ok(if matches!(s.field(name).kw(), Ok("linear")) {
                        wgpu::FilterMode::Linear
                    } else {
                        wgpu::FilterMode::Nearest
                    })
                };
                let address = |name| -> VResult<_> {
                    let v = match s.field(name) {
                        Value::Null => s.field("address"),
                        v => v,
                    };
                    match v {
                        Value::Null => Ok(wgpu::AddressMode::ClampToEdge),
                        value => execute::address(ordinal(
                            value,
                            &["clamp-to-edge", "repeat", "mirror-repeat"],
                        )?),
                    }
                };
                let lod = |name, fallback| match s.field(name) {
                    Value::Null => Ok(fallback),
                    v => v.f32(),
                };
                Bind::NativeSampler(wgpu::SamplerDescriptor {
                    label: None,
                    address_mode_u: address("address-u")?,
                    address_mode_v: address("address-v")?,
                    address_mode_w: address("address-w")?,
                    min_filter: tap("min")?,
                    mag_filter: tap("mag")?,
                    mipmap_filter: if matches!(s.field("mipmap").kw(), Ok("linear")) {
                        wgpu::MipmapFilterMode::Linear
                    } else {
                        wgpu::MipmapFilterMode::Nearest
                    },
                    lod_min_clamp: lod("lod-min", 0.0)?,
                    lod_max_clamp: lod("lod-max", 32.0)?,
                    compare: match s.field("compare") {
                        Value::Null => None,
                        value => Some(compare_function(comparison(value)?)?),
                    },
                    ..Default::default()
                })
            } else {
                Bind::Reference {
                    id: names.id(false, v.field("resource"))?,
                    offset: v.field("offset").wide()?,
                    size: v.field("size").wide()?,
                    dynamic: v.uint("dynamic-offset", 0)?,
                    view: view(v)?,
                }
            };
            Ok(BindRow {
                group: group.try_into().map_err(|_| invalid())?,
                binding: binding.try_into().map_err(|_| invalid())?,
                bind,
            })
        })
        .collect()
}

fn buffer_slice(names: &mut Names, v: &Record<'_>) -> VResult<(u64, u64, u32)> {
    Ok((
        names.id(false, v.field("resource"))?,
        v.field("offset").wide()?,
        v.field("size").wide()?.try_into().map_err(|_| invalid())?,
    ))
}

fn draw(names: &mut Names, r: &Record<'_>) -> VResult<Op> {
    let program = names.id(true, r.field("program"))?;
    let entry = r.field("entry").record()?;
    let d = r.field("draw").record()?;
    let (index, index_format) = match r.field("index") {
        Value::Null => (None, 0),
        i => {
            let i = i.record()?;
            (
                Some(buffer_slice(names, i)?),
                (ordinal(i.field("format"), &["uint16", "uint32"])? + 1) * 2,
            )
        }
    };
    let vertices = r
        .field("vertices")
        .dict()?
        .iter()
        .map(|(slot, value)| {
            let (id, offset, size) = buffer_slice(names, value.record()?)?;
            Ok((slot.narrow()?, id, offset, size))
        })
        .collect::<VResult<_>>()?;
    Ok(Op {
        program,
        vs: entry.field("vertex").text()?.into(),
        fs: entry.field("fragment").text().unwrap_or("").into(),
        compare: 0,
        write: 0,
        blend: 0,
        state: Some(render_state(r)?),
        index_format,
        count: d.field("count").u32()?,
        instances: d.uint("instances", 1)?,
        first: d.uint("first", 0)?,
        first_instance: d.uint("first-instance", 0)?,
        base_vertex: match d.field("base-vertex") {
            Value::Signed(n) => *n,
            _ => 0,
        },
        binds: binding_rows(names, r)?,
        vertices,
        index,
    })
}

fn copy(names: &mut Names, r: &Record<'_>) -> VResult<CopyStep> {
    let source = r.field("source").record()?;
    let dest = r.field("destination").record()?;
    let kind = ordinal(
        r.field("op"),
        &[
            "buffer-to-buffer",
            "buffer-to-texture",
            "texture-to-buffer",
            "texture-to-texture",
        ],
    )?;
    let layout = match r.field("layout") {
        Value::Null => wgpu::TexelCopyBufferLayout::default(),
        v => {
            let v = v.record()?;
            wgpu::TexelCopyBufferLayout {
                offset: v.field("offset").wide()?,
                bytes_per_row: Some(v.field("bytes-per-row").u32()?),
                rows_per_image: Some(v.field("rows-per-image").u32()?),
            }
        }
    };
    let coords = |names: &mut Names, r: &Record<'_>| -> VResult<CopyRef> {
        let [x, y, z] = match r.field("origin") {
            Value::Null => [0, 0, r.uint("layer", 0)?],
            v => dimensions(v)?,
        };
        Ok(CopyRef {
            id: names.id(false, r.field("resource"))?,
            offset: r.field("offset").wide()?,
            mip: r.uint("mip", 0)?,
            origin: wgpu::Origin3d { x, y, z },
            aspect: aspect_code(r.field("aspect"))?,
        })
    };
    Ok(CopyStep {
        kind,
        source: coords(names, source)?,
        destination: coords(names, dest)?,
        layout,
        size: r.field("size").wide()?,
        extent: if kind == 0 {
            [0; 3]
        } else {
            dimensions(r.field("extent"))?
        },
    })
}

fn compute(names: &mut Names, r: &Record<'_>) -> VResult<Vec<ComputeOp>> {
    r.field("ops")
        .seq()?
        .iter()
        .map(|v| {
            let op = v.record()?;
            Ok(ComputeOp {
                program: names.id(true, op.field("program"))?,
                entry: op.field("entry").text()?.into(),
                dispatch: dimensions(op.field("dispatch"))?,
                binds: binding_rows(names, op)?,
                constants: constants(op)?,
            })
        })
        .collect()
}

fn constants<'a>(r: &Record<'a>) -> VResult<Vec<(String, f64)>> {
    r.field("constants")
        .dict()?
        .iter()
        .map(|(key, value)| {
            let value = value.record()?.field("value");
            let n = match value {
                Value::Float(n) => *n,
                Value::Signed(n) => f64::from(*n),
                Value::Unsigned(n) => f64::from(*n),
                Value::Bool(n) => f64::from(u32::from(*n)),
                _ => return Err(invalid()),
            };
            Ok((key.text()?.to_owned(), n))
        })
        .collect()
}
