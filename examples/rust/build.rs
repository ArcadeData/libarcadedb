// SPDX-License-Identifier: Apache-2.0

use std::env;
use std::path::PathBuf;

// Links target/lib (libarcadedb, the C shim) and embeds an rpath to it, so `cargo run` needs no
// DYLD_LIBRARY_PATH / LD_LIBRARY_PATH (macOS SIP strips the former).
fn main() {
    let manifest = PathBuf::from(env::var("CARGO_MANIFEST_DIR").unwrap());
    // ARCADEDB_LIB_DIR: the lib/ directory of an unpacked release
    let libdir = env::var("ARCADEDB_LIB_DIR").map(PathBuf::from).unwrap_or_else(|_| manifest.join("../../target/lib"));
    println!("cargo:rerun-if-env-changed=ARCADEDB_LIB_DIR");
    if env::var("CARGO_CFG_TARGET_OS").unwrap() == "windows" {
        // MSVC looks for <name>.lib, here libarcadedb.lib. No canonicalize(): link.exe rejects the \\?\ paths it returns.
        // There is no rpath: the DLLs have to be on PATH.
        println!("cargo:rustc-link-search=native={}", libdir.display());
        println!("cargo:rustc-link-lib=dylib=libarcadedb");
    } else {
        let libdir = libdir.canonicalize().unwrap_or(libdir);
        println!("cargo:rustc-link-search=native={}", libdir.display());
        println!("cargo:rustc-link-lib=dylib=arcadedb");
        println!("cargo:rustc-link-arg=-Wl,-rpath,{}", libdir.display());
    }
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-changed=../../include/arcadedb.h");
}
