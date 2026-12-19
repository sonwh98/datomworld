//! Independent reader for docs/design/dao.nao.wgpu.flat-codec.md.
//! Values borrow the immutable input. The caller owns copying at the FFI seam.
use std::collections::{BTreeMap, HashMap};
use std::sync::OnceLock;

#[cfg(test)]
mod schema_parity;

const TABLE: &str = include_str!("../../../src/cljc/dao/nao/wgpu/flat_v1.cljc");
const MAX_BATCH: usize = 128 << 20;
const MAX_BLOB: usize = 32 << 20;
const MAX_TEXT: usize = 1 << 20;
const MAX_COMMANDS: usize = 4096;

#[derive(Debug, PartialEq, Eq)]
pub enum Refusal {
    Truncated,
    BadHeader,
    BadVersion,
    BadEnum,
    Bounds,
    Invalid,
}

#[derive(Debug, PartialEq)]
pub enum Value<'a> {
    Null,
    Bool(bool),
    Unsigned(u32),
    Signed(i32),
    Pair { lo: u32, hi: u32 },
    Float(f64),
    Text(&'a str),
    Keyword(Option<&'a str>, &'a str),
    Blob(&'a [u8]),
    Digest(&'a [u8; 32]),
    Sequence(Vec<Value<'a>>),
    Set(Vec<Value<'a>>),
    Record(Record<'a>),
    Dictionary(Vec<(Value<'a>, Value<'a>)>),
}

pub type Record<'a> = BTreeMap<String, Value<'a>>;
type Result<T> = std::result::Result<T, Refusal>;
type Schema = HashMap<&'static str, Vec<&'static str>>;

fn schema() -> &'static Schema {
    static SCHEMA: OnceLock<Schema> = OnceLock::new();
    // The table is a multiline string embedded in a portable namespace.
    SCHEMA.get_or_init(|| {
        TABLE
            .lines()
            .skip_while(|line| line.trim() != "\"")
            .skip(1)
            .take_while(|line| line.trim() != "\")")
            .filter_map(|line| {
                let mut words = line.split_ascii_whitespace();
                Some((words.next()?, words.collect()))
            })
            .collect()
    })
}

fn keyword(token: &str) -> Value<'_> {
    match token.strip_prefix("w/") {
        Some(name) => Value::Keyword(Some("dao.nao.wgpu"), name),
        None => Value::Keyword(None, token),
    }
}

fn field(token: &str) -> String {
    if let Some(name) = token.strip_prefix("w/") {
        format!("dao.nao.wgpu/{name}")
    } else {
        token.to_owned()
    }
}

fn literal(token: &str) -> Result<Value<'_>> {
    if token == "nil" {
        Ok(Value::Null)
    } else if let Some(digits) = token.strip_prefix('#') {
        if !digits.bytes().all(|byte| byte.is_ascii_digit()) {
            return Err(Refusal::Invalid);
        }
        Ok(Value::Unsigned(
            digits.parse().map_err(|_| Refusal::Invalid)?,
        ))
    } else {
        Ok(keyword(token))
    }
}

fn as_record(value: Value<'_>) -> Result<Record<'_>> {
    match value {
        Value::Record(record) => Ok(record),
        _ => Err(Refusal::Invalid),
    }
}

fn matches_selector(selector: &str, value: &Value<'_>) -> bool {
    match (selector, value) {
        ("nil", Value::Null)
        | ("kw", Value::Keyword(..))
        | ("str", Value::Text(_))
        | ("vec", Value::Sequence(_) | Value::Pair { .. })
        | ("num", Value::Unsigned(_))
        | ("map", Value::Record(_)) => true,
        (_, Value::Record(record)) => {
            let (mode, key) = selector.split_at(1);
            matches!(mode, "+" | "-") && (record.contains_key(&field(key)) == (mode == "+"))
        }
        _ => false,
    }
}

struct Cursor<'a> {
    rest: &'a [u8],
    blob_bytes: usize,
}

impl<'a> Cursor<'a> {
    fn new(rest: &'a [u8]) -> Self {
        Self {
            rest,
            blob_bytes: 0,
        }
    }

    fn take(&mut self, len: usize) -> Result<&'a [u8]> {
        let (head, tail) = self.rest.split_at_checked(len).ok_or(Refusal::Truncated)?;
        self.rest = tail;
        Ok(head)
    }

    fn fixed<const N: usize>(&mut self) -> Result<&'a [u8; N]> {
        self.take(N)?.try_into().map_err(|_| Refusal::Truncated)
    }

    fn u32(&mut self) -> Result<u32> {
        Ok(u32::from_le_bytes(*self.fixed()?))
    }

    fn uint(&mut self) -> Result<usize> {
        usize::try_from(self.u32()?).map_err(|_| Refusal::Bounds)
    }

    fn flag(&mut self) -> Result<bool> {
        match self.take(1)?[0] {
            0 => Ok(false),
            1 => Ok(true),
            _ => Err(Refusal::Invalid),
        }
    }

    fn case(&mut self, choices: &[&'static str]) -> Result<(usize, &'static str)> {
        let index = usize::from(self.take(1)?[0]);
        Ok((index, *choices.get(index).ok_or(Refusal::BadEnum)?))
    }

    fn count(&mut self, low: usize, high: usize) -> Result<usize> {
        let n = self.uint()?;
        (low..=high)
            .contains(&n)
            .then_some(n)
            .ok_or(Refusal::Bounds)
    }

    fn text(&mut self, low: usize, high: usize) -> Result<&'a str> {
        let len = self.count(0, MAX_TEXT.min(high * 3))?;
        let text = std::str::from_utf8(self.take(len)?).map_err(|_| Refusal::Invalid)?;
        if !(low..=high).contains(&text.encode_utf16().count()) {
            return Err(Refusal::Bounds);
        }
        Ok(text)
    }

    fn scalar(&mut self, name: &str) -> Result<Value<'a>> {
        Ok(match name {
            "u32" => Value::Unsigned(self.u32()?),
            "positive" => match self.u32()? {
                0 => return Err(Refusal::Invalid),
                value => Value::Unsigned(value),
            },
            "i32" => Value::Signed(i32::from_le_bytes(*self.fixed()?)),
            "pair" | "revision" => {
                let lo = self.u32()?;
                let hi = self.u32()?;
                if name == "revision" && lo == 0 && hi == 0 {
                    return Err(Refusal::Invalid);
                }
                Value::Pair { lo, hi }
            }
            "bool" => Value::Bool(self.flag()?),
            "keyword" => {
                let ns = if self.flag()? {
                    Some(self.text(0, MAX_TEXT)?)
                } else {
                    None
                };
                Value::Keyword(ns, self.text(0, MAX_TEXT)?)
            }
            "blob" => {
                let len = self.count(0, MAX_BLOB)?;
                self.blob_bytes += len;
                if self.blob_bytes > MAX_BLOB {
                    return Err(Refusal::Bounds);
                }
                Value::Blob(self.take(len)?)
            }
            "hex32" => Value::Digest(self.fixed()?),
            "float" | "half-range" => {
                let bits = u64::from_le_bytes(*self.fixed()?);
                let n = f64::from_bits(bits);
                let limit = if name == "float" {
                    f32::MAX as f64
                } else {
                    65504.0
                };
                if bits == (-0.0_f64).to_bits() || !n.is_finite() || n.abs() > limit {
                    return Err(Refusal::Invalid);
                }
                Value::Float(n)
            }
            _ => return Err(Refusal::Invalid),
        })
    }

    fn record(&mut self, schema: &Schema, columns: &[&'static str]) -> Result<Record<'a>> {
        let mut record = Record::new();
        for column in columns {
            if let Some(inline) = column.strip_prefix('+') {
                record.append(&mut as_record(self.read(schema, inline)?)?);
                continue;
            }
            let (key, layout) = column.split_once(':').ok_or(Refusal::Invalid)?;
            let key = if let Some(optional) = key.strip_prefix('?') {
                if !self.flag()? {
                    continue;
                }
                optional
            } else {
                key
            };
            record.insert(field(key), self.read(schema, layout)?);
        }
        Ok(record)
    }

    fn read(&mut self, schema: &Schema, name: &str) -> Result<Value<'a>> {
        let Some(row) = schema.get(name) else {
            return self.scalar(name);
        };
        let (kind, args) = row.split_first().ok_or(Refusal::Invalid)?;
        match (*kind, args) {
            ("record", columns) => self.record(schema, columns).map(Value::Record),
            ("switch", [key, branches @ ..]) => {
                let (_, selected) = self.case(branches)?;
                let (label, layout) = selected.split_once(':').ok_or(Refusal::Invalid)?;
                let mut record = as_record(self.read(schema, layout)?)?;
                record.insert(field(key), keyword(label));
                Ok(Value::Record(record))
            }
            ("choice", branches) => {
                let (index, selected) = self.case(branches)?;
                let (selector, layout) = selected.split_once(':').ok_or(Refusal::Invalid)?;
                let value = self.read(schema, layout)?;
                if !matches_selector(selector, &value)
                    || branches[..index].iter().any(|earlier| {
                        earlier
                            .split_once(':')
                            .is_some_and(|(s, _)| matches_selector(s, &value))
                    })
                {
                    return Err(Refusal::Invalid);
                }
                Ok(value)
            }
            ("literal", [value]) => literal(value),
            ("enum", values) => literal(self.case(values)?.1),
            ("set", [enumeration]) => {
                let ordinals = &schema[enumeration][1..];
                let bits = self.u32()?;
                if bits >> ordinals.len() != 0 {
                    return Err(Refusal::BadEnum);
                }
                ordinals
                    .iter()
                    .enumerate()
                    .filter(|(i, _)| (bits & (1 << i)) != 0)
                    .map(|(_, token)| literal(token))
                    .collect::<Result<_>>()
                    .map(Value::Set)
            }
            ("text", [low, high]) => self.text(bound(low)?, bound(high)?).map(Value::Text),
            ("tuple", members) => members
                .iter()
                .map(|part| self.read(schema, part))
                .collect::<Result<_>>()
                .map(Value::Sequence),
            ("vector", [low, high, element]) => {
                let count = self.count(bound(low)?, bound(high)?)?;
                (0..count)
                    .map(|_| self.read(schema, element))
                    .collect::<Result<_>>()
                    .map(Value::Sequence)
            }
            ("dict", [low, high, key, value]) => {
                let count = self.count(bound(low)?, bound(high)?)?;
                let mut entries = Vec::new();
                let mut previous: Option<&[u8]> = None;
                for _ in 0..count {
                    let start = self.rest;
                    let k = self.read(schema, key)?;
                    let wire_key = &start[..start.len() - self.rest.len()];
                    if previous.is_some_and(|prev| prev >= wire_key) {
                        return Err(Refusal::Invalid);
                    }
                    previous = Some(wire_key);
                    entries.push((k, self.read(schema, value)?));
                }
                Ok(Value::Dictionary(entries))
            }
            ("binding", options) => {
                let slot = self.read(schema, "slot")?;
                let kinds = &schema["binding-kind"][1..];
                let (ordinal, kind) = self.case(kinds)?;
                let stages = self.read(schema, "visibility-set")?;
                let option = options.get(ordinal).ok_or(Refusal::Invalid)?;
                Ok(Value::Sequence(vec![
                    slot,
                    keyword(kind),
                    stages,
                    self.read(schema, option)?,
                ]))
            }
            _ => Err(Refusal::Invalid),
        }
    }
}

fn bound(token: &str) -> Result<usize> {
    token.parse().map_err(|_| Refusal::Invalid)
}

/// Returns records only after validating every byte in the batch.
pub fn decode(batch: &[u8]) -> Result<Vec<Record<'_>>> {
    if batch.len() > MAX_BATCH {
        return Err(Refusal::Bounds);
    }
    let (header, body) = batch.split_at_checked(16).ok_or(Refusal::Truncated)?;
    if &header[..4] != b"DWGB" {
        return Err(Refusal::BadHeader);
    }
    if header[4..6] != [1, 0] {
        return Err(Refusal::BadVersion);
    }
    if header[6..8] != [0, 0] {
        return Err(Refusal::BadHeader);
    }
    let mut framing = Cursor::new(&header[8..]);
    let size = framing.count(0, MAX_BATCH)?;
    match size.cmp(&batch.len()) {
        std::cmp::Ordering::Greater => return Err(Refusal::Truncated),
        std::cmp::Ordering::Less => return Err(Refusal::BadHeader),
        _ => {}
    }
    let count = framing.count(0, MAX_COMMANDS)?;
    let schema = schema();
    let mut outer = Cursor::new(body);
    let mut commands = Vec::new();
    for _ in 0..count {
        let size = outer.uint()?;
        let mut command = Cursor::new(outer.take(size)?);
        let record = as_record(command.read(schema, "command")?)?;
        if !command.rest.is_empty() {
            return Err(Refusal::Invalid);
        }
        commands.push(record);
    }
    if outer.rest.is_empty() {
        Ok(commands)
    } else {
        Err(Refusal::Invalid)
    }
}
