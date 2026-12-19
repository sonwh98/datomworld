// Independent reader for the W2 traces. It reads layout-2 records and the
// versioned Jing CBOR pass without the Clojure encoder or a GPU.
use std::{env, fs};

type Result<T> = std::result::Result<T, String>;

#[derive(Debug)]
enum Value<'a> {
    Int(i64),
    Text(&'a str),
    Bytes(&'a [u8]),
    Array(Vec<Value<'a>>),
    Map(Vec<(Value<'a>, Value<'a>)>),
    Tag(u64, Box<Value<'a>>),
    Null,
    Bool(bool),
}

impl<'a> Value<'a> {
    fn int(&self) -> Result<i64> {
        match self {
            Self::Int(n) => Ok(*n),
            _ => Err("expected integer".into()),
        }
    }

    fn array(&self) -> Result<&[Value<'a>]> {
        match self {
            Self::Array(values) => Ok(values),
            _ => Err("expected array".into()),
        }
    }

    fn number(&self) -> Result<f64> {
        match self {
            Self::Int(n) => Ok(*n as f64),
            Self::Tag(27, frame) => match frame.array()? {
                [Self::Text("dao.jing/float64"), Self::Bytes(payload)] => {
                    let bits = (*payload).try_into().map_err(|_| "bad float width")?;
                    Ok(f64::from_be_bytes(bits))
                }
                _ => Err("expected floating-point frame".into()),
            },
            _ => Err("expected number".into()),
        }
    }

    fn keyword(&self) -> Option<(Option<&str>, &str)> {
        if let Self::Tag(27, frame) = self {
            if let [Self::Text("dao.jing/keyword"), payload] = frame.array().ok()? {
                return match payload.array().ok()? {
                    [Self::Null, Self::Text(name)] => Some((None, name)),
                    [Self::Text(ns), Self::Text(name)] => Some((Some(ns), name)),
                    _ => None,
                };
            }
        }
        None
    }

    fn field(&self, ns: Option<&str>, key: &str) -> Result<&Value<'a>> {
        let Self::Map(entries) = self else {
            return Err("expected map".into());
        };
        entries
            .iter()
            .find_map(|(k, v)| (k.keyword() == Some((ns, key))).then_some(v))
            .ok_or_else(|| format!("missing field {ns:?}/{key}"))
    }

    fn binding(&self, group: i64, slot: i64) -> Result<&Value<'a>> {
        let Self::Map(entries) = self else {
            return Err("expected binding map".into());
        };
        entries
            .iter()
            .find_map(|(k, v)| match k.array().ok()? {
                [Self::Int(g), Self::Int(s)] if (*g, *s) == (group, slot) => Some(v),
                _ => None,
            })
            .ok_or_else(|| format!("missing binding {group}:{slot}"))
    }
}

struct Reader<'a>(&'a [u8]);

impl<'a> Reader<'a> {
    fn take(&mut self, n: usize) -> Result<&'a [u8]> {
        let (bytes, tail) = self.0.split_at_checked(n).ok_or("truncated input")?;
        self.0 = tail;
        Ok(bytes)
    }

    fn be(&mut self, n: usize) -> Result<u64> {
        Ok(self
            .take(n)?
            .iter()
            .fold(0, |acc, b| (acc << 8) | u64::from(*b)))
    }

    fn value(&mut self, depth: u8) -> Result<Value<'a>> {
        if depth > 32 {
            return Err("nesting limit".into());
        }
        let head = self.take(1)?[0];
        let kind = head >> 5;
        let extra = head & 31;
        let n = match extra {
            0..=23 => u64::from(extra),
            24..=27 => {
                let n = self.be(1 << (extra - 24))?;
                let minimum = [24, 256, 65536, 4294967296][usize::from(extra - 24)];
                if n < minimum {
                    return Err("non-minimal CBOR head".into());
                }
                n
            }
            _ => return Err("unsupported CBOR head".into()),
        };
        match kind {
            0 => Ok(Value::Int(n.try_into().map_err(|_| "integer range")?)),
            1 => Ok(Value::Int(
                -1 - i64::try_from(n).map_err(|_| "integer range")?,
            )),
            2 => Ok(Value::Bytes(
                self.take(n.try_into().map_err(|_| "byte length")?)?,
            )),
            3 => Ok(Value::Text(
                std::str::from_utf8(self.take(n.try_into().map_err(|_| "text length")?)?)
                    .map_err(|_| "invalid UTF-8")?,
            )),
            4 | 5 if n > self.0.len() as u64 => Err("impossible collection length".into()),
            4 => (0..n)
                .map(|_| self.value(depth + 1))
                .collect::<Result<Vec<_>>>()
                .map(Value::Array),
            5 => (0..n)
                .map(|_| Ok((self.value(depth + 1)?, self.value(depth + 1)?)))
                .collect::<Result<Vec<_>>>()
                .map(Value::Map),
            6 => Ok(Value::Tag(n, Box::new(self.value(depth + 1)?))),
            7 if n == 20 || n == 21 => Ok(Value::Bool(n == 21)),
            7 if n == 22 => Ok(Value::Null),
            _ => Err(format!("unsupported CBOR major type {kind}")),
        }
    }
}

#[derive(Clone, Debug, Default, PartialEq)]
struct Draw {
    pipeline: i64,
    uniforms: (i64, i64),
    vertices: (i64, i64),
    texture: i64,
    lights: Option<(i64, i64, i64)>,
    viewport: Vec<f64>,
    scissor: Vec<i64>,
    arguments: (i64, i64, i64),
}

fn read_baseline(bytes: &[u8]) -> Result<Vec<Draw>> {
    let mut r = Reader(bytes);
    let head = r.take(12)?;
    if head[..4] != 2_u32.to_le_bytes() {
        return Err("not a layout-2 batch".into());
    }
    let u32_le = |r: &mut Reader<'_>| -> Result<i64> {
        Ok(i64::from(u32::from_le_bytes(
            r.take(4)?.try_into().unwrap(),
        )))
    };
    let i64_le = |r: &mut Reader<'_>| -> Result<i64> {
        Ok(i64::from_le_bytes(r.take(8)?.try_into().unwrap()))
    };
    let mut draws = Vec::new();
    let mut draw = Draw::default();
    let mut passes = 0;
    let mut ends = 0;
    while !r.0.is_empty() {
        let op = u16::from_le_bytes(r.take(2)?.try_into().unwrap());
        match op {
            1 => {
                r.take(40)?;
                passes += 1;
            }
            2 => ends += 1,
            3 => {
                draw.viewport = (0..6)
                    .map(|_| {
                        Ok(f64::from(f32::from_le_bytes(
                            r.take(4)?.try_into().unwrap(),
                        )))
                    })
                    .collect::<Result<_>>()?
            }
            4 => draw.scissor = (0..4).map(|_| u32_le(&mut r)).collect::<Result<_>>()?,
            5 => draw.pipeline = i64_le(&mut r)?,
            6 => draw.vertices = (i64_le(&mut r)?, i64_le(&mut r)?),
            8 => draw.uniforms = (i64_le(&mut r)?, u32_le(&mut r)?),
            9 => {
                r.take(1)?;
                draw.texture = i64_le(&mut r)?;
                r.take(8)?;
            }
            10 => draw.lights = Some((i64_le(&mut r)?, u32_le(&mut r)?, u32_le(&mut r)?)),
            11 => {
                draw.arguments = (u32_le(&mut r)?, u32_le(&mut r)?, u32_le(&mut r)?);
                draws.push(std::mem::take(&mut draw));
            }
            _ => return Err(format!("unsupported layout-2 opcode {op}")),
        }
    }
    if (passes, ends, draws.len()) != (1, 1, 1000) {
        return Err("wrong baseline closure".into());
    }
    Ok(draws)
}

fn ref_id(value: &Value<'_>, key: &str) -> Result<i64> {
    match value.field(None, key)?.array()? {
        [_, Value::Int(id)] => Ok(*id),
        _ => Err("bad logical resource ID".into()),
    }
}

fn offset(value: &Value<'_>) -> Result<i64> {
    match value.field(None, "offset")?.array()? {
        [Value::Int(lo), Value::Int(0)] => Ok(*lo),
        _ => Err("bad W2 offset pair".into()),
    }
}

fn read_canonical(bytes: &[u8]) -> Result<Vec<Draw>> {
    let mut r = Reader(bytes);
    let frame = r.value(0)?;
    let [Value::Int(1), body] = frame.array()? else {
        return Err("not a version-1 canonical command".into());
    };
    let device = Some("dao.nao.wgpu");
    if body.field(device, "op")?.keyword() != Some((device, "pass"))
        || !matches!(body.field(device, "present?")?, Value::Bool(true))
        || !r.0.is_empty()
    {
        return Err("expected one complete presenting pass".into());
    }
    let [step] = body.field(device, "steps")?.array()? else {
        return Err("expected exactly one ordered step".into());
    };
    step.field(None, "ops")?
        .array()?
        .iter()
        .map(|op| {
            let bind = op.field(None, "bind")?;
            let uniforms = bind.binding(0, 0)?;
            let texture = bind.binding(1, 0)?;
            bind.binding(1, 1)?.field(None, "sampler")?;
            let Value::Map(vertex_slots) = op.field(None, "vertices")? else {
                return Err("expected vertex slots".into());
            };
            let [(Value::Int(0), vertex)] = vertex_slots.as_slice() else {
                return Err("expected one vertex slot".into());
            };
            let args = op.field(None, "draw")?;
            let count = args.field(None, "count")?.int()?;
            if vertex.field(None, "size")?.int()? != count * 48
                || uniforms.field(None, "size")?.int()? != 192
            {
                return Err("warmed payload slice width changed".into());
            }
            let lights = bind
                .binding(2, 0)
                .ok()
                .map(|v| {
                    Ok::<_, String>((
                        ref_id(v, "resource")?,
                        offset(v)?,
                        (v.field(None, "size")?.int()? - 48) / 48,
                    ))
                })
                .transpose()?;
            Ok(Draw {
                pipeline: ref_id(op, "program")?,
                uniforms: (
                    ref_id(uniforms, "resource")?,
                    uniforms.field(None, "dynamic-offset")?.int()?,
                ),
                vertices: (ref_id(vertex, "resource")?, offset(vertex)?),
                texture: ref_id(texture, "resource")?,
                lights,
                viewport: op
                    .field(None, "viewport")?
                    .array()?
                    .iter()
                    .map(Value::number)
                    .collect::<Result<_>>()?,
                scissor: op
                    .field(None, "scissor")?
                    .array()?
                    .iter()
                    .map(Value::int)
                    .collect::<Result<_>>()?,
                arguments: (
                    count,
                    args.field(None, "first")?.int()?,
                    args.field(None, "instances")?.int()?,
                ),
            })
        })
        .collect()
}

fn main() -> Result<()> {
    let paths: Vec<_> = env::args().skip(1).collect();
    let [baseline, canonical] = paths.as_slice() else {
        return Err("usage: p2_w2_reader LAYOUT2.bin CANONICAL.cbor".into());
    };
    let baseline = read_baseline(&fs::read(baseline).map_err(|e| e.to_string())?)?;
    let canonical = read_canonical(&fs::read(canonical).map_err(|e| e.to_string())?)?;
    if baseline.len() != canonical.len() {
        return Err("draw counts differ".into());
    }
    for (i, (left, right)) in baseline.iter().zip(&canonical).enumerate() {
        if left != right {
            return Err(format!("draw {i} differs: {left:?} vs {right:?}"));
        }
    }
    let textured = baseline.iter().filter(|d| d.arguments.0 == 6).count();
    let lit = baseline.iter().filter(|d| d.lights.is_some()).count();
    if (textured, lit) != (400, 200) {
        return Err("mismatched descriptor mix".into());
    }
    println!(
        "Matched all 1,000 draws, 400 textured quads, 400 plain triangles, 200 lit triangles."
    );
    Ok(())
}
