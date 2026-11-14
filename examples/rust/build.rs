// SPDX-License-Identifier: Apache-2.0

use std::env;
use std::path::PathBuf;

// Links target/lib (libarcadedb, the C shim) and embeds an rpath to it, so `cargo run` needs no
// DYLD_LIBRARY_PATH / LD_LIBRARY_PATH (macOS SIP strips the former).
fn main() {
    let manifest = PathBuf::from(env::var("CARGO_MANIFEST_DIR").unwrap());
    let libdir = manifest.join("../../target/lib");
    let libdir = libdir.canonicalize().unwrap_or(libdir);
    println!("cargo:rustc-link-search=native={}", libdir.display());
    println!("cargo:rustc-link-lib=dylib=arcadedb");
    println!("cargo:rustc-link-arg=-Wl,-rpath,{}", libdir.display());
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-changed=../../include/arcadedb.h");
}
