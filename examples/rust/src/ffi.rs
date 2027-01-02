// SPDX-License-Identifier: Apache-2.0

//! Raw declarations of include/arcadedb.h (ABI version 1). Handles are u64 ids, 0 means none; status is
//! 0 (ARCADEDB_OK) or 1 (ARCADEDB_ERROR); every status call takes a trailing `error_json` out-parameter.
//! scripts/check-rust-ffi.sh fails when this set of functions differs from the header's.
// The demo uses a subset of the declared constants and functions; the file mirrors the whole header.
#![allow(dead_code)]

use std::os::raw::{c_char, c_int};

pub type Database = u64;
pub type Session = u64;
pub type QueryResult = u64;
pub type Value = u64;
pub type Params = u64;
pub type Status = i32;

pub const OK: Status = 0;
pub const ERROR: Status = 1;

pub const OPEN_CREATE: c_int = 1;

pub const KIND_NULL: c_int = 0;
pub const KIND_BOOL: c_int = 1;
pub const KIND_INT: c_int = 2;
pub const KIND_FLOAT: c_int = 3;
pub const KIND_DECIMAL: c_int = 4;
pub const KIND_STRING: c_int = 5;
pub const KIND_BYTES: c_int = 6;
pub const KIND_DATE: c_int = 7;
pub const KIND_DATETIME: c_int = 8;
pub const KIND_TIME: c_int = 9;
pub const KIND_DURATION: c_int = 10;
pub const KIND_RID: c_int = 11;
pub const KIND_RECORD: c_int = 12;
pub const KIND_LIST: c_int = 13;
pub const KIND_MAP: c_int = 14;
pub const KIND_VECTOR: c_int = 15;
pub const KIND_OTHER: c_int = 16;

pub const RECORD_VERTEX: c_int = 1;
pub const RECORD_EDGE: c_int = 2;

extern "C" {
    pub fn arcadedb_abi_version() -> c_int;
    pub fn arcadedb_free_string(s: *mut c_char);
    pub fn arcadedb_shutdown();
    pub fn arcadedb_thread_release();

    pub fn arcadedb_database_open(path: *const c_char, flags: c_int, out: *mut Database, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_database_open_with(
        path: *const c_char,
        flags: c_int,
        settings: Params,
        out: *mut Database,
        error_json: *mut *mut c_char,
    ) -> Status;
    pub fn arcadedb_database_set_read_your_writes(db: Database, enabled: u8, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_database_close(db: Database, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_database_restore(
        archive: *const c_char,
        path: *const c_char,
        encryption_key: *const c_char,
        error_json: *mut *mut c_char,
    ) -> Status;

    pub fn arcadedb_session_open(db: Database, out: *mut Session, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_session_close(s: Session, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_begin(s: Session, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_commit(s: Session, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_rollback(s: Session, error_json: *mut *mut c_char) -> Status;

    pub fn arcadedb_query(
        s: Session,
        language: *const c_char,
        text: *const c_char,
        params: Params,
        out: *mut QueryResult,
        error_json: *mut *mut c_char,
    ) -> Status;
    pub fn arcadedb_command(
        s: Session,
        language: *const c_char,
        text: *const c_char,
        params: Params,
        out: *mut QueryResult,
        error_json: *mut *mut c_char,
    ) -> Status;

    pub fn arcadedb_command_batch(
        s: Session,
        language: *const c_char,
        text: *const c_char,
        params: *const Params,
        count: usize,
        error_json: *mut *mut c_char,
    ) -> Status;

    pub fn arcadedb_result_next(r: QueryResult, row: *mut Value, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_result_next_rows(
        r: QueryResult,
        max_rows: usize,
        buf: *mut *const u8,
        len: *mut usize,
        n_rows: *mut usize,
        error_json: *mut *mut c_char,
    ) -> Status;
    pub fn arcadedb_result_close(r: QueryResult);

    pub fn arcadedb_value_kind(v: Value) -> c_int;
    pub fn arcadedb_value_bool(v: Value, out: *mut u8, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_value_int(v: Value, out: *mut i64, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_value_float(v: Value, out: *mut f64, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_value_string(v: Value, len: *mut usize) -> *const c_char;
    pub fn arcadedb_value_bytes(v: Value, len: *mut usize) -> *const u8;
    pub fn arcadedb_value_date(v: Value, year: *mut i32, month: *mut i32, day: *mut i32, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_value_datetime(
        v: Value,
        epoch_seconds: *mut i64,
        nanos: *mut i32,
        offset_seconds: *mut i32,
        has_offset: *mut u8,
        error_json: *mut *mut c_char,
    ) -> Status;
    pub fn arcadedb_value_zone(v: Value) -> *const c_char;
    pub fn arcadedb_value_time(
        v: Value,
        nanos_of_day: *mut i64,
        offset_seconds: *mut i32,
        has_offset: *mut u8,
        error_json: *mut *mut c_char,
    ) -> Status;
    pub fn arcadedb_value_duration(v: Value, seconds: *mut i64, nanos: *mut i32, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_value_rid(v: Value, bucket: *mut i32, position: *mut i64, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_value_record_type(v: Value) -> *const c_char;
    pub fn arcadedb_value_record_kind(v: Value) -> c_int;
    pub fn arcadedb_value_record_properties(v: Value) -> Value;
    pub fn arcadedb_value_edge_out(v: Value, bucket: *mut i32, position: *mut i64, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_value_edge_in(v: Value, bucket: *mut i32, position: *mut i64, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_value_list_len(v: Value) -> usize;
    pub fn arcadedb_value_list_get(v: Value, i: usize) -> Value;
    pub fn arcadedb_value_map_len(v: Value) -> usize;
    pub fn arcadedb_value_map_key(v: Value, i: usize, len: *mut usize) -> *const c_char;
    pub fn arcadedb_value_map_value(v: Value, i: usize) -> Value;
    pub fn arcadedb_value_map_get(v: Value, key: *const c_char) -> Value;
    pub fn arcadedb_value_vector_dim(v: Value) -> usize;
    pub fn arcadedb_value_vector_copy(v: Value, dst: *mut f32, dim: usize, error_json: *mut *mut c_char) -> Status;

    pub fn arcadedb_params_new() -> Params;
    pub fn arcadedb_params_free(p: Params);
    pub fn arcadedb_params_put_null(p: Params, name: *const c_char, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_bool(p: Params, name: *const c_char, value: u8, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_int(p: Params, name: *const c_char, value: i64, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_float(p: Params, name: *const c_char, value: f64, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_decimal(p: Params, name: *const c_char, text: *const c_char, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_string(p: Params, name: *const c_char, value: *const c_char, len: usize, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_bytes(p: Params, name: *const c_char, value: *const u8, len: usize, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_date(p: Params, name: *const c_char, year: i32, month: i32, day: i32, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_datetime(
        p: Params,
        name: *const c_char,
        epoch_seconds: i64,
        nanos: i32,
        offset_seconds: i32,
        has_offset: u8,
        zone_id: *const c_char,
        error_json: *mut *mut c_char,
    ) -> Status;
    pub fn arcadedb_params_put_rid(p: Params, name: *const c_char, bucket: i32, position: i64, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_vector(p: Params, name: *const c_char, value: *const f32, dim: usize, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_list(p: Params, name: *const c_char, child: *mut Params, error_json: *mut *mut c_char) -> Status;
    pub fn arcadedb_params_put_map(p: Params, name: *const c_char, child: *mut Params, error_json: *mut *mut c_char) -> Status;
}
