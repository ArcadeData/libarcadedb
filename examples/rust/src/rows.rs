// SPDX-License-Identifier: Apache-2.0

//! Decodes the buffer of arcadedb_result_next_rows; the layout is ROWS ENCODING in arcadedb.h. Panics on a malformed buffer.

use crate::ffi;

#[derive(Debug, PartialEq, Clone, Copy)]
pub struct Rid {
    pub bucket: i32,
    pub position: i64,
}

/// Times stay as the plain numbers of the encoding; a real binding would map them to its own types.
#[derive(Debug, PartialEq)]
#[allow(dead_code)] // the demo reads only some of the kinds
pub enum Decoded {
    Null,
    Bool(bool),
    Int(i64),
    Float(f64),
    Decimal(String),
    Str(String),
    Other(String),
    Bytes(Vec<u8>),
    Date { year: i32, month: u8, day: u8 },
    DateTime { epoch_seconds: i64, nanos: i32, offset_seconds: Option<i32>, zone: String },
    Time { nanos_of_day: i64, offset_seconds: Option<i32> },
    Duration { seconds: i64, nanos: i32 },
    Rid(Rid),
    Record { kind: i32, type_name: String, rid: Rid, ends: Option<(Rid, Rid)>, properties: Vec<(String, Decoded)> },
    List(Vec<Decoded>),
    Map(Vec<(String, Decoded)>),
    Vector(Vec<f32>),
}

impl Decoded {
    /// The value under `key` of a map or of a record's properties.
    pub fn get(&self, key: &str) -> Option<&Decoded> {
        match self {
            Decoded::Map(entries) | Decoded::Record { properties: entries, .. } => entries.iter().find(|(k, _)| k == key).map(|(_, v)| v),
            _ => None,
        }
    }
}

struct Decoder<'a> {
    buf: &'a [u8],
    names: Vec<String>,
}

pub fn decode(buf: &[u8], n_rows: usize) -> Vec<Decoded> {
    let mut d = Decoder { buf, names: Vec::new() };
    let rows = (0..n_rows).map(|_| d.value()).collect();
    assert!(d.buf.is_empty(), "{} bytes left after the last row", d.buf.len());
    rows
}

impl Decoder<'_> {
    fn take(&mut self, n: usize) -> &[u8] {
        let (head, tail) = self.buf.split_at(n);
        self.buf = tail;
        head
    }

    fn array<const N: usize>(&mut self) -> [u8; N] {
        self.take(N).try_into().expect("take returns N bytes")
    }

    fn u8(&mut self) -> u8 {
        self.array::<1>()[0]
    }

    fn i32(&mut self) -> i32 {
        i32::from_le_bytes(self.array())
    }

    fn i64(&mut self) -> i64 {
        i64::from_le_bytes(self.array())
    }

    fn count(&mut self) -> usize {
        u32::from_le_bytes(self.array()) as usize
    }

    fn bytes(&mut self) -> Vec<u8> {
        let n = self.count();
        self.take(n).to_vec()
    }

    fn text(&mut self) -> String {
        String::from_utf8(self.bytes()).expect("text is UTF-8")
    }

    fn rid(&mut self) -> Rid {
        Rid { bucket: self.i32(), position: self.i64() }
    }

    /// has_offset and offset_seconds.
    fn offset(&mut self) -> Option<i32> {
        let has_offset = self.u8() != 0;
        let seconds = self.i32();
        has_offset.then_some(seconds)
    }

    /// A map key or type name: its text comes only with the first use of its id.
    fn name(&mut self) -> String {
        let id = self.count();
        if id == self.names.len() {
            let text = self.text();
            self.names.push(text);
        }
        self.names[id].clone()
    }

    fn entries(&mut self) -> Vec<(String, Decoded)> {
        (0..self.count()).map(|_| (self.name(), self.value())).collect()
    }

    fn value(&mut self) -> Decoded {
        match i32::from(self.u8()) {
            ffi::KIND_NULL => Decoded::Null,
            ffi::KIND_BOOL => Decoded::Bool(self.u8() != 0),
            ffi::KIND_INT => Decoded::Int(self.i64()),
            ffi::KIND_FLOAT => Decoded::Float(f64::from_le_bytes(self.array())),
            ffi::KIND_DECIMAL => Decoded::Decimal(self.text()),
            ffi::KIND_STRING => Decoded::Str(self.text()),
            ffi::KIND_OTHER => Decoded::Other(self.text()),
            ffi::KIND_BYTES => Decoded::Bytes(self.bytes()),
            // struct fields are evaluated in the order they are written, which is the order of the encoding
            ffi::KIND_DATE => Decoded::Date { year: self.i32(), month: self.u8(), day: self.u8() },
            ffi::KIND_DATETIME => {
                Decoded::DateTime { epoch_seconds: self.i64(), nanos: self.i32(), offset_seconds: self.offset(), zone: self.text() }
            }
            ffi::KIND_TIME => Decoded::Time { nanos_of_day: self.i64(), offset_seconds: self.offset() },
            ffi::KIND_DURATION => Decoded::Duration { seconds: self.i64(), nanos: self.i32() },
            ffi::KIND_RID => Decoded::Rid(self.rid()),
            ffi::KIND_RECORD => {
                let kind = i32::from(self.u8());
                let type_name = self.name();
                let rid = self.rid();
                let ends = (kind == ffi::RECORD_EDGE).then(|| (self.rid(), self.rid()));
                Decoded::Record { kind, type_name, rid, ends, properties: self.entries() }
            }
            ffi::KIND_LIST => Decoded::List((0..self.count()).map(|_| self.value()).collect()),
            ffi::KIND_MAP => Decoded::Map(self.entries()),
            ffi::KIND_VECTOR => Decoded::Vector((0..self.count()).map(|_| f32::from_le_bytes(self.array())).collect()),
            kind => panic!("unknown value kind {}", kind),
        }
    }
}
