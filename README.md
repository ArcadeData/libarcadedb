# libarcadedb

[![CI](https://github.com/ArcadeData/libarcadedb/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/ArcadeData/libarcadedb/actions/workflows/ci.yml)
[![codecov](https://codecov.io/github/ArcadeData/libarcadedb/graph/badge.svg?token=NIpSXRwR3X)](https://codecov.io/github/ArcadeData/libarcadedb)
[![Latest release](https://img.shields.io/github/v/release/ArcadeData/libarcadedb)](https://github.com/ArcadeData/libarcadedb/releases/latest)
[![License](https://img.shields.io/github/license/ArcadeData/libarcadedb)](LICENSE)

Embed ArcadeDB without a JVM. libarcadedb packages the engine as a GraalVM native library with a typed C API.

[C API](include/arcadedb.h) · [Examples in C, Go, and Rust](examples/README.md) · [Build from source](#build) · [Contributing](CONTRIBUTING.md)

For `arcadedb_params_put_datetime`, pass the nanoseconds within the second (0 to 999999999) for local, offset, and zoned values.

To read many rows from a language with slow foreign calls, use `arcadedb_result_next_rows`: one call returns a batch of rows in one buffer. The [header](include/arcadedb.h) documents the encoding, and the [Go](examples/go/rows.go) and [Rust](examples/rust/src/rows.rs) examples decode it.

To set engine settings such as `arcadedb.txWalFlush` for one database, open it with `arcadedb_database_open_with`. The settings are saved with the database.

## Quickstart

1. Download the [latest release](https://github.com/ArcadeData/libarcadedb/releases/latest) for your [platform](#supported-platforms) and verify the archive against `SHA256SUMS`.
2. Run the [C demo](examples/c/demo.c) from the matching source tag. Follow the commands for [Linux and macOS](examples/README.md#linux-and-macos) or [Windows](examples/README.md#windows).
3. Include [`arcadedb.h`](include/arcadedb.h) in your application and [ship both libraries](#library-layout). The header explains ownership, threading, errors, and shutdown.

## Import, export, and backup

Run these SQL statements with `arcadedb_command`. Each one returns a row with a `result` column.

```sql
IMPORT DATABASE 'file:///data/people.csv' WITH documentType = 'Person', documentsFileType = 'csv'
EXPORT DATABASE file://people.jsonl.tgz
BACKUP DATABASE
```

| Statement | Formats | Location |
|---|---|---|
| `IMPORT DATABASE` | CSV, JSON, XML, RDF N-Triples, Word2Vec, GloVe, an OrientDB export, a Neo4j JSON export, an ArcadeDB JSONL export; plain or compressed (gzip, zip) | A local file |
| `EXPORT DATABASE` | ArcadeDB JSONL (`.jsonl.tgz`) | `exports/` below the current directory |
| `BACKUP DATABASE` | Zip archive | `backups/<database name>/` below the current directory |

- Sources are local files only. An `http://` or `https://` source fails with the category `ARGUMENT` (in a `sqlscript`, `VALIDATION`).
- GraphML and GraphSON are not supported.
- A Neo4j export has one JSON object per line. Do not give it the extension `.jsonl`: that extension selects the ArcadeDB format.
- Outside an explicit transaction, an import commits in batches. A failed import can leave the earlier batches in the database. Inside an explicit transaction, you commit or roll back the whole import, and it stays in memory until then. An import in a `sqlscript` or in `arcadedb_command_batch` also stays in memory until the implicit transaction ends.
- A missing or malformed source fails with the category `VALIDATION`. When a setting has an invalid value, the call succeeds, but `result` is `FAIL` and `reason` gives the cause.

To restore a backup, call `arcadedb_database_restore` with the path of the archive and the path of a new database, and then open the database. Pass the key if you made the backup with `WITH encryptionKey = '...'`, and `NULL` if not. The [header](include/arcadedb.h) documents the errors and what a failed restore leaves on disk.

The Cypher clause `LOAD CSV` also reads local files: `LOAD CSV WITH HEADERS FROM 'file:///data/people.csv' AS row ...`.

## Supported platforms

The table covers builds from `main`. Release `26.12.1` has archives only for Linux x86_64 and macOS arm64. For Linux arm64 or Windows x64, choose a release with a matching archive or [build from `main`](#build).

| Platform | Release archive | Needs |
|---|---|---|
| Linux x86_64 | `linux-x86_64.tar.gz` | glibc 2.34 or newer and an x86-64-v3 CPU (AVX2) |
| Linux arm64 | `linux-aarch64.tar.gz` | glibc 2.34 or newer and an ARMv8.1-A CPU |
| macOS arm64 | `macos-arm64.tar.gz` | macOS 15.0 or newer |
| Windows x64 | `windows-x86_64.zip` | An x86-64-v3 CPU (AVX2) and the latest Microsoft Visual C++ v14 Redistributable (x64) |

The Linux arm64 build supports 64K pages. CI tests it on 4K pages.

## Library layout

Link against `libarcadedb` and ship it alongside `libarcadedb_core`. On Linux and macOS both libraries go in `lib/`. The shim loads the core from its own directory.

On Windows, link against `libarcadedb.lib` and keep both DLLs next to the executable or on `PATH`. Release archives put the import library in `lib/` and the DLLs in `bin/`. A source build puts all three in `target/lib` by default.

The [C shim](src/main/c/shim.c) exposes the public `arcadedb_*` API. It ships separately because the Native Image linker would hide its public symbols on Linux and macOS. It creates one GraalVM isolate per process on first use and attaches each calling thread. The core contains the engine and the internal `arcadedb__raw_*` entry points.

## Build

```bash
mvn verify                                       # JVM build and tests (JDK 25)

export GRAALVM_HOME=/path/to/graalvm-ce-25.4.4.1.1   # on macOS, the Contents/Home directory
scripts/build-native.sh                          # native library into target/lib (tens of minutes)
scripts/check-exports.sh                         # every function of the header is exported
scripts/run-c-smoke.sh                           # C smoke test against target/lib
```

On Windows run these in Git Bash from an x64 Visual Studio 2022 (17.5 or newer) developer environment, which provides `cl`.

See the [build script](scripts/build-native.sh) for the output directory, Maven arguments, and native-image options. Set `XMX` to change the builder heap (default `14g`).

## Releases

Each [release](https://github.com/ArcadeData/libarcadedb/releases) uses the ArcadeDB engine version as its tag. Check the ABI separately with `arcadedb_abi_version()`.

The [release workflow](.github/workflows/release.yml) packages the libraries, header, license, notices, and CycloneDX dependency list.

## Contributing and security

See the [contribution guide](CONTRIBUTING.md) and [code of conduct](CODE_OF_CONDUCT.md). [Report vulnerabilities privately](SECURITY.md).
