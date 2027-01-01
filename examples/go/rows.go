// SPDX-License-Identifier: Apache-2.0

package main

import (
	"encoding/binary"
	"fmt"
	"math"
)

// Record is a decoded document, vertex or edge; Out and In are set for an edge.
type Record struct {
	Kind         int
	Type         string
	RID, Out, In RID
	Properties   map[string]any
}

// RID is a record id.
type RID struct {
	Bucket   int32
	Position int64
}

// rowsDecoder reads the buffer of arcadedb_result_next_rows; the layout is ROWS ENCODING in arcadedb.h. Times stay as the
// plain numbers of the encoding, a real binding would map them to its own types. It panics on a malformed buffer.
type rowsDecoder struct {
	buf   []byte
	names []string
}

func decodeRows(buf []byte, n int) []any {
	d := rowsDecoder{buf: buf}
	rows := make([]any, n)
	for i := range rows {
		rows[i] = d.value()
	}
	if len(d.buf) != 0 {
		panic(fmt.Sprintf("%d bytes left after the last row", len(d.buf)))
	}
	return rows
}

func (d *rowsDecoder) take(n int) []byte {
	b := d.buf[:n]
	d.buf = d.buf[n:]
	return b
}

func (d *rowsDecoder) u8() int      { return int(d.take(1)[0]) }
func (d *rowsDecoder) u32() int     { return int(binary.LittleEndian.Uint32(d.take(4))) }
func (d *rowsDecoder) i32() int32   { return int32(binary.LittleEndian.Uint32(d.take(4))) }
func (d *rowsDecoder) i64() int64   { return int64(binary.LittleEndian.Uint64(d.take(8))) }
func (d *rowsDecoder) text() string { return string(d.take(d.u32())) }

func (d *rowsDecoder) rid() RID {
	bucket := d.i32()
	return RID{bucket, d.i64()}
}

// name reads a map key or type name: its text comes only with the first use of its id.
func (d *rowsDecoder) name() string {
	id := d.u32()
	if id == len(d.names) {
		d.names = append(d.names, d.text())
	}
	return d.names[id]
}

func (d *rowsDecoder) entries() map[string]any {
	n := d.u32()
	m := make(map[string]any, n)
	for i := 0; i < n; i++ {
		key := d.name()
		m[key] = d.value()
	}
	return m
}

func (d *rowsDecoder) value() any {
	switch kind := d.u8(); kind {
	case 0: // NULL
		return nil
	case 1: // BOOL
		return d.u8() != 0
	case 2: // INT
		return d.i64()
	case 3: // FLOAT
		return math.Float64frombits(uint64(d.i64()))
	case 4, 5, 16: // DECIMAL, STRING, OTHER
		return d.text()
	case 6: // BYTES
		return append([]byte{}, d.take(d.u32())...)
	case 7: // DATE: year, month, day
		year := d.i32()
		month := d.u8()
		return [3]int{int(year), month, d.u8()}
	case 8: // DATETIME: epoch seconds, nanos, has offset, offset seconds, zone id
		secs, nanos, hasOffset, offset := d.i64(), d.i32(), d.u8() != 0, d.i32()
		return []any{secs, nanos, hasOffset, offset, d.text()}
	case 9: // TIME: nanos of day, has offset, offset seconds
		nanos, hasOffset := d.i64(), d.u8() != 0
		return []any{nanos, hasOffset, d.i32()}
	case 10: // DURATION: seconds, nanos
		secs := d.i64()
		return []any{secs, d.i32()}
	case 11: // RID
		return d.rid()
	case 12: // RECORD
		r := Record{Kind: d.u8()}
		r.Type = d.name()
		r.RID = d.rid()
		if r.Kind == 2 { // EDGE
			r.Out = d.rid()
			r.In = d.rid()
		}
		r.Properties = d.entries()
		return r
	case 13: // LIST
		list := make([]any, d.u32())
		for i := range list {
			list[i] = d.value()
		}
		return list
	case 14: // MAP
		return d.entries()
	case 15: // VECTOR
		vector := make([]float32, d.u32())
		for i := range vector {
			vector[i] = math.Float32frombits(uint32(d.i32()))
		}
		return vector
	default:
		panic(fmt.Sprintf("unknown value kind %d", kind))
	}
}
