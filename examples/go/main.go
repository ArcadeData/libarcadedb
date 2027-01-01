// SPDX-License-Identifier: Apache-2.0

// libarcadedb Go demo: schema, typed params, queries, record walking and error handling over the typed C ABI, through raw
// cgo calls. Exits non-zero on any failed check.
package main

/*
#cgo CFLAGS: -I${SRCDIR}/include
#cgo !windows LDFLAGS: -L${SRCDIR}/../../target/lib -larcadedb -Wl,-rpath,${SRCDIR}/../../target/lib
// MinGW links the DLL directly; Windows has no rpath, so the DLLs have to be on PATH
#cgo windows LDFLAGS: -L${SRCDIR}/../../target/lib -larcadedb
#include <stdlib.h>
#include "arcadedb.h"
*/
import "C"

import (
	"fmt"
	"log"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"unsafe"
)

var failures = 0

func check(cond bool, what string) {
	if cond {
		fmt.Printf("  ok   %s\n", what)
		return
	}
	_, _, line, _ := runtime.Caller(1)
	fmt.Printf("  FAIL %s (line %d)\n", what, line)
	failures++
}

// takeError converts an error_json out-parameter to a Go string and frees the native copy.
func takeError(err *C.char) string {
	if err == nil {
		return ""
	}
	s := C.GoString(err)
	C.arcadedb_free_string(err)
	return s
}

// try runs a status-returning call; it returns the status and the error JSON ("" on success).
func try(call func(errp **C.char) C.arcadedb_status) (C.arcadedb_status, string) {
	var err *C.char
	st := call(&err)
	return st, takeError(err)
}

// must aborts the demo on an unexpected error: nothing after it can be trusted.
func must(what string, call func(errp **C.char) C.arcadedb_status) {
	st, e := try(call)
	if st != C.ARCADEDB_OK {
		log.Fatalf("FATAL %s: %s", what, e)
	}
}

func cstr(s string) *C.char { return C.CString(s) }

func goStr(p *C.char, n C.size_t) string { return C.GoStringN(p, C.int(n)) }

func indent(depth int) { fmt.Print(strings.Repeat("  ", depth)) }

func printRecord(v C.arcadedb_value, depth int) {
	kinds := []string{"document", "vertex", "edge"}
	var bucket C.int32_t
	var pos C.int64_t
	kind := int(C.arcadedb_value_record_kind(v))
	typ := "?"
	if t := C.arcadedb_value_record_type(v); t != nil {
		typ = C.GoString(t)
	}
	must("record rid", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_rid(v, &bucket, &pos, e) })
	kindName := "?"
	if kind >= 0 && kind <= 2 {
		kindName = kinds[kind]
	}
	fmt.Printf("%s %s #%d:%d\n", kindName, typ, bucket, pos)
	if kind == C.ARCADEDB_RECORD_EDGE {
		must("edge out", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_edge_out(v, &bucket, &pos, e) })
		indent(depth + 1)
		fmt.Printf("out = #%d:%d\n", bucket, pos)
		must("edge in", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_edge_in(v, &bucket, &pos, e) })
		indent(depth + 1)
		fmt.Printf("in  = #%d:%d\n", bucket, pos)
	}
	indent(depth + 1)
	fmt.Print("properties: ")
	printValue(C.arcadedb_value_record_properties(v), depth+1)
}

// printValue prints any value, recursing into lists, maps and record properties.
func printValue(v C.arcadedb_value, depth int) {
	var n C.size_t
	switch C.arcadedb_value_kind(v) {
	case C.ARCADEDB_KIND_NULL:
		fmt.Println("null")
	case C.ARCADEDB_KIND_BOOL:
		var b C.uint8_t
		must("bool", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_bool(v, &b, e) })
		fmt.Println(b != 0)
	case C.ARCADEDB_KIND_INT:
		var i C.int64_t
		must("int", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_int(v, &i, e) })
		fmt.Println(int64(i))
	case C.ARCADEDB_KIND_FLOAT:
		var d C.double
		must("float", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_float(v, &d, e) })
		fmt.Printf("%g\n", float64(d))
	case C.ARCADEDB_KIND_DECIMAL:
		s := C.arcadedb_value_string(v, &n)
		fmt.Printf("decimal %q\n", goStr(s, n))
	case C.ARCADEDB_KIND_STRING:
		s := C.arcadedb_value_string(v, &n)
		fmt.Printf("%q\n", goStr(s, n))
	case C.ARCADEDB_KIND_BYTES:
		p := C.arcadedb_value_bytes(v, &n)
		fmt.Printf("bytes[%d]\n", len(C.GoBytes(unsafe.Pointer(p), C.int(n))))
	case C.ARCADEDB_KIND_DATE:
		var y, m, d C.int32_t
		must("date", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_date(v, &y, &m, &d, e) })
		fmt.Printf("date %04d-%02d-%02d\n", y, m, d)
	case C.ARCADEDB_KIND_DATETIME:
		var secs C.int64_t
		var nanos, off C.int32_t
		var hasOff C.uint8_t
		must("datetime", func(e **C.char) C.arcadedb_status {
			return C.arcadedb_value_datetime(v, &secs, &nanos, &off, &hasOff, e)
		})
		zone := "none"
		if z := C.arcadedb_value_zone(v); z != nil {
			zone = C.GoString(z)
		}
		fmt.Printf("datetime epoch=%d.%09d offset=%s zone=%s\n", secs, nanos, yesNo(hasOff != 0), zone)
	case C.ARCADEDB_KIND_TIME:
		var nanos C.int64_t
		var off C.int32_t
		var hasOff C.uint8_t
		must("time", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_time(v, &nanos, &off, &hasOff, e) })
		fmt.Printf("time nanos_of_day=%d\n", nanos)
	case C.ARCADEDB_KIND_DURATION:
		var secs C.int64_t
		var nanos C.int32_t
		must("duration", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_duration(v, &secs, &nanos, e) })
		fmt.Printf("duration %ds %dns\n", secs, nanos)
	case C.ARCADEDB_KIND_RID:
		var bucket C.int32_t
		var pos C.int64_t
		must("rid", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_rid(v, &bucket, &pos, e) })
		fmt.Printf("rid #%d:%d\n", bucket, pos)
	case C.ARCADEDB_KIND_RECORD:
		printRecord(v, depth)
	case C.ARCADEDB_KIND_LIST:
		n := C.arcadedb_value_list_len(v)
		fmt.Printf("list[%d]\n", n)
		for i := C.size_t(0); i < n; i++ {
			indent(depth + 1)
			fmt.Printf("[%d] ", i)
			printValue(C.arcadedb_value_list_get(v, i), depth+1)
		}
	case C.ARCADEDB_KIND_MAP:
		cnt := C.arcadedb_value_map_len(v)
		fmt.Printf("map{%d}\n", cnt)
		for i := C.size_t(0); i < cnt; i++ {
			k := C.arcadedb_value_map_key(v, i, &n)
			indent(depth + 1)
			fmt.Printf("%q = ", goStr(k, n))
			printValue(C.arcadedb_value_map_value(v, i), depth+1)
		}
	case C.ARCADEDB_KIND_VECTOR:
		dim := C.arcadedb_value_vector_dim(v)
		f := make([]float32, dim)
		if dim > 0 {
			must("vector", func(e **C.char) C.arcadedb_status {
				return C.arcadedb_value_vector_copy(v, (*C.float)(unsafe.Pointer(&f[0])), dim, e)
			})
		}
		parts := make([]string, len(f))
		for i, x := range f {
			parts[i] = fmt.Sprintf("%g", x)
		}
		fmt.Printf("vector[%s]\n", strings.Join(parts, ", "))
	case C.ARCADEDB_KIND_OTHER:
		s := C.arcadedb_value_string(v, &n)
		fmt.Printf("other %q\n", goStr(s, n))
	default:
		fmt.Println("<invalid value handle>")
		failures++
	}
}

func yesNo(b bool) string {
	if b {
		return "yes"
	}
	return "no"
}

// run executes a command that returns no rows of interest and closes its result.
func run(s C.arcadedb_session, lang, text string, p C.arcadedb_params) {
	cl, ct := cstr(lang), cstr(text)
	defer C.free(unsafe.Pointer(cl))
	defer C.free(unsafe.Pointer(ct))
	var r C.arcadedb_result
	must(text, func(e **C.char) C.arcadedb_status { return C.arcadedb_command(s, cl, ct, p, &r, e) })
	C.arcadedb_result_close(r)
}

// query runs a query and aborts on failure.
func query(s C.arcadedb_session, lang, text string, p C.arcadedb_params) C.arcadedb_result {
	cl, ct := cstr(lang), cstr(text)
	defer C.free(unsafe.Pointer(cl))
	defer C.free(unsafe.Pointer(ct))
	var r C.arcadedb_result
	must(text, func(e **C.char) C.arcadedb_status { return C.arcadedb_query(s, cl, ct, p, &r, e) })
	return r
}

func next(r C.arcadedb_result) C.arcadedb_value {
	var row C.arcadedb_value
	must("next", func(e **C.char) C.arcadedb_status { return C.arcadedb_result_next(r, &row, e) })
	return row
}

// nextRows reads up to max rows with one call and decodes them; no rows means the end.
func nextRows(r C.arcadedb_result, max int) []any {
	var buf *C.uint8_t
	var n, rows C.size_t
	must("next rows", func(e **C.char) C.arcadedb_status {
		return C.arcadedb_result_next_rows(r, C.size_t(max), &buf, &n, &rows, e)
	})
	return decodeRows(unsafe.Slice((*byte)(unsafe.Pointer(buf)), int(n)), int(rows))
}

func mapGet(v C.arcadedb_value, key string) C.arcadedb_value {
	k := cstr(key)
	defer C.free(unsafe.Pointer(k))
	return C.arcadedb_value_map_get(v, k)
}

func putString(p C.arcadedb_params, name, value string) {
	cn := cstr(name)
	defer C.free(unsafe.Pointer(cn))
	cv := C.CBytes([]byte(value))
	defer C.free(cv)
	must("put "+name, func(e **C.char) C.arcadedb_status {
		return C.arcadedb_params_put_string(p, cn, (*C.char)(cv), C.size_t(len(value)), e)
	})
}

func putFloat(p C.arcadedb_params, name string, value float64) {
	cn := cstr(name)
	defer C.free(unsafe.Pointer(cn))
	must("put "+name, func(e **C.char) C.arcadedb_status { return C.arcadedb_params_put_float(p, cn, C.double(value), e) })
}

// personParams fills a person's typed params.
func personParams(name string, y, m, d int, score float64, emb [3]float32) C.arcadedb_params {
	p := C.arcadedb_params_new()
	putString(p, "name", name)
	cb := cstr("born")
	defer C.free(unsafe.Pointer(cb))
	must("put born", func(e **C.char) C.arcadedb_status {
		return C.arcadedb_params_put_date(p, cb, C.int32_t(y), C.int32_t(m), C.int32_t(d), e)
	})
	putFloat(p, "score", score)
	ce := cstr("emb")
	defer C.free(unsafe.Pointer(ce))
	must("put emb", func(e **C.char) C.arcadedb_status {
		return C.arcadedb_params_put_vector(p, ce, (*C.float)(unsafe.Pointer(&emb[0])), 3, e)
	})
	return p
}

func main() {
	// A session is bound to the OS thread that opened it: keep this goroutine on one thread for the whole run.
	runtime.LockOSThread()

	fmt.Println("1. ABI version")
	check(C.arcadedb_abi_version() == 1, "arcadedb_abi_version() == 1")

	fmt.Println("2. Open a database and a session")
	dir, derr := os.MkdirTemp("", "libarcadedb-go-demo-")
	if derr != nil {
		log.Fatal(derr)
	}
	path := filepath.Join(dir, "demo-db")
	cpath := cstr(path)
	var db C.arcadedb_database
	var s C.arcadedb_session
	must("open", func(e **C.char) C.arcadedb_status {
		return C.arcadedb_database_open(cpath, C.ARCADEDB_OPEN_CREATE, &db, e)
	})
	C.free(unsafe.Pointer(cpath))
	must("session open", func(e **C.char) C.arcadedb_status { return C.arcadedb_session_open(db, &s, e) })
	fmt.Printf("  database at %s\n", path)

	fmt.Println("3. SQL schema")
	run(s, "sql", "CREATE VERTEX TYPE Person", 0)
	run(s, "sql", "CREATE VERTEX TYPE City", 0)
	run(s, "sql", "CREATE EDGE TYPE LivesIn", 0)
	run(s, "sql", "CREATE PROPERTY Person.name STRING", 0)
	run(s, "sql", "CREATE PROPERTY Person.born DATE", 0)
	run(s, "sql", "CREATE PROPERTY Person.score DOUBLE", 0)
	run(s, "sql", "CREATE PROPERTY Person.embedding ARRAY_OF_FLOATS", 0)
	run(s, "sql", "CREATE INDEX ON Person (name) UNIQUE", 0)

	fmt.Println("4. Cypher with typed params, in a transaction")
	const createPerson = "CREATE (:Person {name: $name, born: $born, score: $score, embedding: $emb})"
	annEmb := [3]float32{0.1, 0.2, 0.3}
	bobEmb := [3]float32{0.3, 0.2, 0.1}
	must("begin", func(e **C.char) C.arcadedb_status { return C.arcadedb_begin(s, e) })
	p := personParams("Ann", 1990, 5, 17, 0.75, annEmb)
	run(s, "opencypher", createPerson, p)
	C.arcadedb_params_free(p)
	p = personParams("Bob", 1985, 1, 2, 0.5, bobEmb)
	run(s, "opencypher", createPerson, p)
	C.arcadedb_params_free(p)
	run(s, "opencypher", "CREATE (:City {name: 'Rome'})", 0)
	run(s, "opencypher", "MATCH (p:Person), (c:City {name: 'Rome'}) CREATE (p)-[:LivesIn]->(c)", 0)
	must("commit", func(e **C.char) C.arcadedb_status { return C.arcadedb_commit(s, e) })

	fmt.Println("5. SQL query with a named parameter")
	p = C.arcadedb_params_new()
	putFloat(p, "min", 0.6)
	r := query(s, "sql", "SELECT name, born FROM Person WHERE score > :min ORDER BY name", p)
	C.arcadedb_params_free(p)
	rows := 0
	for {
		row := next(r)
		if row == 0 {
			break
		}
		rows++
		check(C.arcadedb_value_kind(row) == C.ARCADEDB_KIND_MAP, "row is a MAP")
		fmt.Printf("  row %d: ", rows)
		printValue(row, 1)
		var n C.size_t
		name := C.arcadedb_value_string(mapGet(row, "name"), &n)
		check(name != nil && goStr(name, n) == "Ann", "name is Ann")
		born := mapGet(row, "born")
		var y, m, d C.int32_t
		isDate := C.arcadedb_value_kind(born) == C.ARCADEDB_KIND_DATE
		if isDate {
			must("born is a DATE", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_date(born, &y, &m, &d, e) })
		} else {
			log.Fatal("FATAL born is a DATE")
		}
		check(y == 1990 && m == 5 && d == 17, "born is 1990-05-17")
	}
	check(rows == 1, "exactly one row")
	C.arcadedb_result_close(r)

	fmt.Println("6. Cypher query returning records and a projection")
	var romeB C.int32_t = -1
	var romeP C.int64_t = -1
	r = query(s, "opencypher", "MATCH (c:City {name: 'Rome'}) RETURN c", 0)
	row := next(r)
	check(row != 0 && C.arcadedb_value_kind(row) == C.ARCADEDB_KIND_RECORD, "single-element RETURN is a RECORD row")
	must("rome rid", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_rid(row, &romeB, &romeP, e) })
	C.arcadedb_result_close(r)

	r = query(s, "opencypher", "MATCH (p:Person)-[r:LivesIn]->(c:City) RETURN p, r, c.name AS city ORDER BY p.name", 0)
	rows = 0
	for {
		row = next(r)
		if row == 0 {
			break
		}
		rows++
		fmt.Printf("  row %d: ", rows)
		printValue(row, 1)
		person := mapGet(row, "p")
		edge := mapGet(row, "r")
		city := mapGet(row, "city")
		check(C.arcadedb_value_kind(person) == C.ARCADEDB_KIND_RECORD && C.arcadedb_value_record_kind(person) == C.ARCADEDB_RECORD_VERTEX,
			"p is a VERTEX")
		check(C.arcadedb_value_kind(edge) == C.ARCADEDB_KIND_RECORD && C.arcadedb_value_record_kind(edge) == C.ARCADEDB_RECORD_EDGE,
			"r is an EDGE")
		var ib C.int32_t = -2
		var ip C.int64_t = -2
		must("edge in", func(e **C.char) C.arcadedb_status { return C.arcadedb_value_edge_in(edge, &ib, &ip, e) })
		check(ib == romeB && ip == romeP, "edge in equals the RID of Rome")
		var n C.size_t
		cs := C.arcadedb_value_string(city, &n)
		check(cs != nil && goStr(cs, n) == "Rome", "city is \"Rome\"")
	}
	check(rows == 2, "two rows")
	C.arcadedb_result_close(r)

	fmt.Println("   Nested lists and maps (a list of maps)")
	r = query(s, "opencypher", "MATCH (p:Person) RETURN collect({name: p.name, tags: [1, 'x']}) AS people", 0)
	row = next(r)
	fmt.Print("  ")
	printValue(row, 1)
	check(row != 0 && C.arcadedb_value_kind(mapGet(row, "people")) == C.ARCADEDB_KIND_LIST, "collect returns a LIST")
	C.arcadedb_result_close(r)

	fmt.Println("   The same rows in batches: one call per batch instead of calls per value")
	r = query(s, "opencypher", "MATCH (p:Person)-[r:LivesIn]->(c:City) RETURN p, r, c.name AS city ORDER BY p.name", 0)
	rows = 0
	for batch := nextRows(r, 1000); len(batch) > 0; batch = nextRows(r, 1000) {
		for _, b := range batch {
			rows++
			fmt.Printf("  row %d: %v\n", rows, b)
			columns := b.(map[string]any)
			person, edge := columns["p"].(Record), columns["r"].(Record)
			check(person.Type == "Person" && person.Properties["name"] == []string{"Ann", "Bob"}[rows-1], "p is the expected person")
			check(edge.Out == person.RID && edge.In == RID{int32(romeB), int64(romeP)}, "r goes from p to Rome")
			check(columns["city"] == "Rome", "city is \"Rome\"")
		}
	}
	check(rows == 2, "two rows")
	C.arcadedb_result_close(r)

	fmt.Println("7. Error handling")
	p = personParams("Ann", 2000, 1, 1, 0.1, annEmb)
	cl, ct := cstr("opencypher"), cstr(createPerson)
	var dr C.arcadedb_result
	st, ej := try(func(e **C.char) C.arcadedb_status { return C.arcadedb_command(s, cl, ct, p, &dr, e) })
	C.free(unsafe.Pointer(cl))
	C.free(unsafe.Pointer(ct))
	C.arcadedb_params_free(p)
	check(st == C.ARCADEDB_ERROR, "duplicate insert fails")
	fmt.Printf("  error_json: %s\n", ej)
	check(strings.Contains(ej, `"category":"DUPLICATED_KEY"`), "category DUPLICATED_KEY")
	check(strings.Contains(ej, `"retryable":false`), "retryable false")

	cl, ct = cstr("sql"), cstr("SELEC nonsense FROM")
	st, ej = try(func(e **C.char) C.arcadedb_status { return C.arcadedb_query(s, cl, ct, 0, &dr, e) })
	C.free(unsafe.Pointer(cl))
	C.free(unsafe.Pointer(ct))
	check(st == C.ARCADEDB_ERROR, "parse error fails")
	fmt.Printf("  error_json: %s\n", ej)
	check(strings.Contains(ej, `"category":"PARSING"`), "category PARSING")

	fmt.Println("8. Close and shut down")
	must("session close", func(e **C.char) C.arcadedb_status { return C.arcadedb_session_close(s, e) })
	must("database close", func(e **C.char) C.arcadedb_status { return C.arcadedb_database_close(db, e) })
	C.arcadedb_shutdown()

	if rerr := os.RemoveAll(dir); rerr != nil {
		fmt.Printf("  note: could not remove %s\n", dir)
	}
	if failures != 0 {
		fmt.Printf("FAILED: %d check(s)\n", failures)
		os.Exit(1)
	}
	fmt.Println("demo passed")
}
