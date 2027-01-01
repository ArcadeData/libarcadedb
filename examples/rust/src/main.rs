// SPDX-License-Identifier: Apache-2.0

//! libarcadedb Rust demo: schema, typed params, queries, record walking and error handling over the typed C ABI,
//! through the raw declarations in ffi.rs. Exits non-zero on any failed check.

mod ffi;
mod rows;

use std::ffi::{CStr, CString};
use std::os::raw::c_char;
use std::process;
use std::ptr;
use std::slice;
use std::sync::atomic::{AtomicU32, Ordering};

use rows::{Decoded, Rid};

use ffi::{Database, Params, QueryResult, Session, Status, Value};

static FAILURES: AtomicU32 = AtomicU32::new(0);

macro_rules! check {
    ($cond:expr, $what:expr) => {
        if $cond {
            println!("  ok   {}", $what);
        } else {
            println!("  FAIL {} (line {})", $what, line!());
            FAILURES.fetch_add(1, Ordering::SeqCst);
        }
    };
}

/// Copies an error_json out-parameter into a String and frees the native copy. NULL gives "".
fn take_error(err: *mut c_char) -> String {
    if err.is_null() {
        return String::new();
    }
    let s = unsafe { CStr::from_ptr(err) }.to_string_lossy().into_owned();
    unsafe { ffi::arcadedb_free_string(err) };
    s
}

/// Runs a status-returning call; returns the status and the error JSON ("" on success).
fn try_call(call: impl FnOnce(*mut *mut c_char) -> Status) -> (Status, String) {
    let mut err: *mut c_char = ptr::null_mut();
    let st = call(&mut err);
    (st, take_error(err))
}

/// Aborts the demo on an unexpected error: nothing after it can be trusted.
fn must(what: &str, call: impl FnOnce(*mut *mut c_char) -> Status) {
    let (st, e) = try_call(call);
    if st != ffi::OK {
        println!("FATAL {}: {}", what, e);
        process::exit(1);
    }
}

fn cs(s: &str) -> CString {
    CString::new(s).expect("no NUL byte in a demo string")
}

/// The bytes behind a library-owned pointer, empty for NULL.
fn bytes<'a>(p: *const u8, len: usize) -> &'a [u8] {
    if p.is_null() {
        &[]
    } else {
        unsafe { slice::from_raw_parts(p, len) }
    }
}

/// A library-owned UTF-8 string of `len` bytes (copied lossily for printing).
fn text(p: *const c_char, len: usize) -> String {
    String::from_utf8_lossy(bytes(p as *const u8, len)).into_owned()
}

/// A library-owned NUL-terminated string, None for NULL.
fn cstr(p: *const c_char) -> Option<String> {
    if p.is_null() {
        None
    } else {
        Some(unsafe { CStr::from_ptr(p) }.to_string_lossy().into_owned())
    }
}

/// The string value of `v` as bytes, None when it is not a string.
fn value_bytes(v: Value) -> Option<Vec<u8>> {
    let mut len = 0usize;
    let p = unsafe { ffi::arcadedb_value_string(v, &mut len) };
    if p.is_null() {
        None
    } else {
        Some(bytes(p as *const u8, len).to_vec())
    }
}

fn indent(depth: usize) {
    print!("{}", "  ".repeat(depth));
}

/// Prints a record: type, kind, RID, edge endpoints and properties.
fn print_record(v: Value, depth: usize) {
    const KINDS: [&str; 3] = ["document", "vertex", "edge"];
    let kind = unsafe { ffi::arcadedb_value_record_kind(v) };
    let rtype = cstr(unsafe { ffi::arcadedb_value_record_type(v) });
    let (mut bucket, mut pos) = (0i32, 0i64);
    must("record rid", |e| unsafe { ffi::arcadedb_value_rid(v, &mut bucket, &mut pos, e) });
    let kind_name = if (0..=2).contains(&kind) { KINDS[kind as usize] } else { "?" };
    println!("{} {} #{}:{}", kind_name, rtype.as_deref().unwrap_or("?"), bucket, pos);
    if kind == ffi::RECORD_EDGE {
        must("edge out", |e| unsafe { ffi::arcadedb_value_edge_out(v, &mut bucket, &mut pos, e) });
        indent(depth + 1);
        println!("out = #{}:{}", bucket, pos);
        must("edge in", |e| unsafe { ffi::arcadedb_value_edge_in(v, &mut bucket, &mut pos, e) });
        indent(depth + 1);
        println!("in  = #{}:{}", bucket, pos);
    }
    indent(depth + 1);
    print!("properties: ");
    print_value(unsafe { ffi::arcadedb_value_record_properties(v) }, depth + 1);
}

/// Prints any value, recursing into lists, maps and record properties.
fn print_value(v: Value, depth: usize) {
    let mut len = 0usize;
    match unsafe { ffi::arcadedb_value_kind(v) } {
        ffi::KIND_NULL => println!("null"),
        ffi::KIND_BOOL => {
            let mut b = 0u8;
            must("bool", |e| unsafe { ffi::arcadedb_value_bool(v, &mut b, e) });
            println!("{}", b != 0);
        }
        ffi::KIND_INT => {
            let mut i = 0i64;
            must("int", |e| unsafe { ffi::arcadedb_value_int(v, &mut i, e) });
            println!("{}", i);
        }
        ffi::KIND_FLOAT => {
            let mut d = 0f64;
            must("float", |e| unsafe { ffi::arcadedb_value_float(v, &mut d, e) });
            println!("{}", d);
        }
        ffi::KIND_DECIMAL => {
            let s = unsafe { ffi::arcadedb_value_string(v, &mut len) };
            println!("decimal \"{}\"", text(s, len));
        }
        ffi::KIND_STRING => {
            let s = unsafe { ffi::arcadedb_value_string(v, &mut len) };
            println!("\"{}\"", text(s, len));
        }
        ffi::KIND_BYTES => {
            unsafe { ffi::arcadedb_value_bytes(v, &mut len) };
            println!("bytes[{}]", len);
        }
        ffi::KIND_DATE => {
            let (mut y, mut m, mut d) = (0i32, 0i32, 0i32);
            must("date", |e| unsafe { ffi::arcadedb_value_date(v, &mut y, &mut m, &mut d, e) });
            println!("date {:04}-{:02}-{:02}", y, m, d);
        }
        ffi::KIND_DATETIME => {
            let (mut secs, mut nanos, mut off, mut has_off) = (0i64, 0i32, 0i32, 0u8);
            must("datetime", |e| unsafe { ffi::arcadedb_value_datetime(v, &mut secs, &mut nanos, &mut off, &mut has_off, e) });
            let zone = cstr(unsafe { ffi::arcadedb_value_zone(v) });
            println!(
                "datetime epoch={}.{:09} offset={} zone={}",
                secs,
                nanos,
                if has_off != 0 { "yes" } else { "no" },
                zone.as_deref().unwrap_or("none")
            );
        }
        ffi::KIND_TIME => {
            let (mut nanos, mut off, mut has_off) = (0i64, 0i32, 0u8);
            must("time", |e| unsafe { ffi::arcadedb_value_time(v, &mut nanos, &mut off, &mut has_off, e) });
            println!("time nanos_of_day={}", nanos);
        }
        ffi::KIND_DURATION => {
            let (mut secs, mut nanos) = (0i64, 0i32);
            must("duration", |e| unsafe { ffi::arcadedb_value_duration(v, &mut secs, &mut nanos, e) });
            println!("duration {}s {}ns", secs, nanos);
        }
        ffi::KIND_RID => {
            let (mut bucket, mut pos) = (0i32, 0i64);
            must("rid", |e| unsafe { ffi::arcadedb_value_rid(v, &mut bucket, &mut pos, e) });
            println!("rid #{}:{}", bucket, pos);
        }
        ffi::KIND_RECORD => print_record(v, depth),
        ffi::KIND_LIST => {
            let n = unsafe { ffi::arcadedb_value_list_len(v) };
            println!("list[{}]", n);
            for i in 0..n {
                indent(depth + 1);
                print!("[{}] ", i);
                print_value(unsafe { ffi::arcadedb_value_list_get(v, i) }, depth + 1);
            }
        }
        ffi::KIND_MAP => {
            let n = unsafe { ffi::arcadedb_value_map_len(v) };
            println!("map{{{}}}", n);
            for i in 0..n {
                let k = unsafe { ffi::arcadedb_value_map_key(v, i, &mut len) };
                indent(depth + 1);
                print!("\"{}\" = ", text(k, len));
                print_value(unsafe { ffi::arcadedb_value_map_value(v, i) }, depth + 1);
            }
        }
        ffi::KIND_VECTOR => {
            let dim = unsafe { ffi::arcadedb_value_vector_dim(v) };
            let mut f = vec![0f32; dim];
            must("vector", |e| unsafe { ffi::arcadedb_value_vector_copy(v, f.as_mut_ptr(), dim, e) });
            let parts: Vec<String> = f.iter().map(|x| x.to_string()).collect();
            println!("vector[{}]", parts.join(", "));
        }
        ffi::KIND_OTHER => {
            let s = unsafe { ffi::arcadedb_value_string(v, &mut len) };
            println!("other \"{}\"", text(s, len));
        }
        _ => {
            println!("<invalid value handle>");
            FAILURES.fetch_add(1, Ordering::SeqCst);
        }
    }
}

/// Runs a command that returns no rows of interest and closes its result.
fn run(s: Session, lang: &str, stmt: &str, p: Params) {
    let (l, t) = (cs(lang), cs(stmt));
    let mut r: QueryResult = 0;
    must(stmt, |e| unsafe { ffi::arcadedb_command(s, l.as_ptr(), t.as_ptr(), p, &mut r, e) });
    unsafe { ffi::arcadedb_result_close(r) };
}

fn put_float(p: Params, name: &str, value: f64) {
    let n = cs(name);
    must("put float", |e| unsafe { ffi::arcadedb_params_put_float(p, n.as_ptr(), value, e) });
}

/// Fills a person's typed params.
fn person_params(name: &str, y: i32, m: i32, d: i32, score: f64, emb: &[f32; 3]) -> Params {
    let p = unsafe { ffi::arcadedb_params_new() };
    let (k_name, k_born, k_emb) = (cs("name"), cs("born"), cs("emb"));
    must("put name", |e| unsafe { ffi::arcadedb_params_put_string(p, k_name.as_ptr(), name.as_ptr() as *const c_char, name.len(), e) });
    must("put born", |e| unsafe { ffi::arcadedb_params_put_date(p, k_born.as_ptr(), y, m, d, e) });
    put_float(p, "score", score);
    must("put emb", |e| unsafe { ffi::arcadedb_params_put_vector(p, k_emb.as_ptr(), emb.as_ptr(), emb.len(), e) });
    p
}

fn query(s: Session, lang: &str, stmt: &str, p: Params, what: &str) -> QueryResult {
    let (l, t) = (cs(lang), cs(stmt));
    let mut r: QueryResult = 0;
    must(what, |e| unsafe { ffi::arcadedb_query(s, l.as_ptr(), t.as_ptr(), p, &mut r, e) });
    r
}

fn next(r: QueryResult, what: &str) -> Value {
    let mut row: Value = 0;
    must(what, |e| unsafe { ffi::arcadedb_result_next(r, &mut row, e) });
    row
}

/// Reads up to `max` rows with one call and decodes them; no rows means the end.
fn next_rows(r: QueryResult, max: usize) -> Vec<Decoded> {
    let mut buf: *const u8 = ptr::null();
    let (mut len, mut n_rows) = (0usize, 0usize);
    must("next rows", |e| unsafe { ffi::arcadedb_result_next_rows(r, max, &mut buf, &mut len, &mut n_rows, e) });
    rows::decode(bytes(buf, len), n_rows)
}

fn map_get(row: Value, key: &str) -> Value {
    let k = cs(key);
    unsafe { ffi::arcadedb_value_map_get(row, k.as_ptr()) }
}

fn kind(v: Value) -> i32 {
    unsafe { ffi::arcadedb_value_kind(v) }
}

fn main() {
    println!("1. ABI version");
    check!(unsafe { ffi::arcadedb_abi_version() } == 1, "arcadedb_abi_version() == 1");

    println!("2. Open a database and a session");
    let dir = std::env::temp_dir().join(format!("libarcadedb-rust-demo-{}-{}", process::id(), std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0)));
    if let Err(e) = std::fs::create_dir_all(&dir) {
        println!("cannot create {}: {}", dir.display(), e);
        process::exit(1);
    }
    let path = dir.join("demo-db");
    let c_path = cs(path.to_str().expect("temp path is UTF-8"));
    let (mut db, mut s): (Database, Session) = (0, 0);
    must("open", |e| unsafe { ffi::arcadedb_database_open(c_path.as_ptr(), ffi::OPEN_CREATE, &mut db, e) });
    must("session open", |e| unsafe { ffi::arcadedb_session_open(db, &mut s, e) });
    println!("  database at {}", path.display());

    println!("3. SQL schema");
    run(s, "sql", "CREATE VERTEX TYPE Person", 0);
    run(s, "sql", "CREATE VERTEX TYPE City", 0);
    run(s, "sql", "CREATE EDGE TYPE LivesIn", 0);
    run(s, "sql", "CREATE PROPERTY Person.name STRING", 0);
    run(s, "sql", "CREATE PROPERTY Person.born DATE", 0);
    run(s, "sql", "CREATE PROPERTY Person.score DOUBLE", 0);
    run(s, "sql", "CREATE PROPERTY Person.embedding ARRAY_OF_FLOATS", 0);
    run(s, "sql", "CREATE INDEX ON Person (name) UNIQUE", 0);

    println!("4. Cypher with typed params, in a transaction");
    const CREATE_PERSON: &str = "CREATE (:Person {name: $name, born: $born, score: $score, embedding: $emb})";
    let ann_emb = [0.1f32, 0.2, 0.3];
    let bob_emb = [0.3f32, 0.2, 0.1];
    must("begin", |e| unsafe { ffi::arcadedb_begin(s, e) });
    let mut p = person_params("Ann", 1990, 5, 17, 0.75, &ann_emb);
    run(s, "opencypher", CREATE_PERSON, p);
    unsafe { ffi::arcadedb_params_free(p) };
    p = person_params("Bob", 1985, 1, 2, 0.5, &bob_emb);
    run(s, "opencypher", CREATE_PERSON, p);
    unsafe { ffi::arcadedb_params_free(p) };
    run(s, "opencypher", "CREATE (:City {name: 'Rome'})", 0);
    run(s, "opencypher", "MATCH (p:Person), (c:City {name: 'Rome'}) CREATE (p)-[:LivesIn]->(c)", 0);
    must("commit", |e| unsafe { ffi::arcadedb_commit(s, e) });

    println!("5. SQL query with a named parameter");
    p = unsafe { ffi::arcadedb_params_new() };
    put_float(p, "min", 0.6);
    let mut r = query(s, "sql", "SELECT name, born FROM Person WHERE score > :min ORDER BY name", p, "sql query");
    unsafe { ffi::arcadedb_params_free(p) };
    let mut rows = 0;
    loop {
        let row = next(r, "next");
        if row == 0 {
            break;
        }
        rows += 1;
        check!(kind(row) == ffi::KIND_MAP, "row is a MAP");
        print!("  row {}: ", rows);
        print_value(row, 1);
        let name = value_bytes(map_get(row, "name"));
        check!(name.as_deref() == Some(b"Ann".as_slice()), "name is Ann");
        let born = map_get(row, "born");
        let (mut y, mut m, mut d) = (0i32, 0i32, 0i32);
        must("born is a DATE", |e| {
            if kind(born) == ffi::KIND_DATE {
                unsafe { ffi::arcadedb_value_date(born, &mut y, &mut m, &mut d, e) }
            } else {
                ffi::ERROR
            }
        });
        check!(y == 1990 && m == 5 && d == 17, "born is 1990-05-17");
    }
    check!(rows == 1, "exactly one row");
    unsafe { ffi::arcadedb_result_close(r) };

    println!("6. Cypher query returning records and a projection");
    r = query(s, "opencypher", "MATCH (c:City {name: 'Rome'}) RETURN c", 0, "rome query");
    let mut row = next(r, "rome next");
    check!(row != 0 && kind(row) == ffi::KIND_RECORD, "single-element RETURN is a RECORD row");
    let (mut rome_b, mut rome_p) = (-1i32, -1i64);
    must("rome rid", |e| unsafe { ffi::arcadedb_value_rid(row, &mut rome_b, &mut rome_p, e) });
    unsafe { ffi::arcadedb_result_close(r) };

    r = query(s, "opencypher", "MATCH (p:Person)-[r:LivesIn]->(c:City) RETURN p, r, c.name AS city ORDER BY p.name", 0, "graph query");
    rows = 0;
    loop {
        row = next(r, "next");
        if row == 0 {
            break;
        }
        rows += 1;
        print!("  row {}: ", rows);
        print_value(row, 1);
        let person = map_get(row, "p");
        let edge = map_get(row, "r");
        let city = map_get(row, "city");
        check!(
            kind(person) == ffi::KIND_RECORD && unsafe { ffi::arcadedb_value_record_kind(person) } == ffi::RECORD_VERTEX,
            "p is a VERTEX"
        );
        check!(
            kind(edge) == ffi::KIND_RECORD && unsafe { ffi::arcadedb_value_record_kind(edge) } == ffi::RECORD_EDGE,
            "r is an EDGE"
        );
        let (mut ib, mut ip) = (-2i32, -2i64);
        must("edge in", |e| unsafe { ffi::arcadedb_value_edge_in(edge, &mut ib, &mut ip, e) });
        check!(ib == rome_b && ip == rome_p, "edge in equals the RID of Rome");
        check!(value_bytes(city).as_deref() == Some(b"Rome".as_slice()), "city is \"Rome\"");
    }
    check!(rows == 2, "two rows");
    unsafe { ffi::arcadedb_result_close(r) };

    println!("   Nested lists and maps (a list of maps)");
    r = query(s, "opencypher", "MATCH (p:Person) RETURN collect({name: p.name, tags: [1, 'x']}) AS people", 0, "nested query");
    row = next(r, "nested next");
    print!("  ");
    print_value(row, 1);
    check!(row != 0 && kind(map_get(row, "people")) == ffi::KIND_LIST, "collect returns a LIST");
    unsafe { ffi::arcadedb_result_close(r) };

    println!("   The same rows in batches: one call per batch instead of calls per value");
    r = query(s, "opencypher", "MATCH (p:Person)-[r:LivesIn]->(c:City) RETURN p, r, c.name AS city ORDER BY p.name", 0, "batch query");
    rows = 0;
    loop {
        let batch = next_rows(r, 1000);
        if batch.is_empty() {
            break;
        }
        for columns in &batch {
            rows += 1;
            println!("  row {}: {:?}", rows, columns);
            let expected = Decoded::Str(["Ann", "Bob"][rows - 1].to_string());
            let person_rid = match columns.get("p") {
                Some(person @ Decoded::Record { rid, .. }) if person.get("name") == Some(&expected) => Some(*rid),
                _ => None,
            };
            check!(person_rid.is_some(), "p is the expected person");
            let rome = Rid { bucket: rome_b, position: rome_p };
            check!(
                matches!(columns.get("r"), Some(Decoded::Record { ends: Some((from, to)), .. }) if Some(*from) == person_rid && *to == rome),
                "r goes from p to Rome"
            );
            check!(columns.get("city") == Some(&Decoded::Str("Rome".to_string())), "city is \"Rome\"");
        }
    }
    check!(rows == 2, "two rows");
    unsafe { ffi::arcadedb_result_close(r) };

    println!("7. Error handling");
    p = person_params("Ann", 2000, 1, 1, 0.1, &ann_emb);
    let (lang, stmt) = (cs("opencypher"), cs(CREATE_PERSON));
    let mut dr: QueryResult = 0;
    let (st, ej) = try_call(|e| unsafe { ffi::arcadedb_command(s, lang.as_ptr(), stmt.as_ptr(), p, &mut dr, e) });
    unsafe { ffi::arcadedb_params_free(p) };
    check!(st == ffi::ERROR, "duplicate insert fails");
    println!("  error_json: {}", if ej.is_empty() { "(none)" } else { &ej });
    check!(ej.contains("\"category\":\"DUPLICATED_KEY\""), "category DUPLICATED_KEY");
    check!(ej.contains("\"retryable\":false"), "retryable false");

    let (sql, bad) = (cs("sql"), cs("SELEC nonsense FROM"));
    let (st, ej) = try_call(|e| unsafe { ffi::arcadedb_query(s, sql.as_ptr(), bad.as_ptr(), 0, &mut dr, e) });
    check!(st == ffi::ERROR, "parse error fails");
    println!("  error_json: {}", if ej.is_empty() { "(none)" } else { &ej });
    check!(ej.contains("\"category\":\"PARSING\""), "category PARSING");

    println!("8. Close and shut down");
    must("session close", |e| unsafe { ffi::arcadedb_session_close(s, e) });
    must("database close", |e| unsafe { ffi::arcadedb_database_close(db, e) });
    unsafe { ffi::arcadedb_shutdown() };

    if let Err(e) = std::fs::remove_dir_all(&dir) {
        println!("  note: could not remove {}: {}", dir.display(), e);
    }

    let failures = FAILURES.load(Ordering::SeqCst);
    if failures != 0 {
        println!("FAILED: {} check(s)", failures);
        process::exit(1);
    }
    println!("demo passed");
}
