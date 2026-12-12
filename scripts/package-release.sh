#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Packages the libraries of this platform into OUTDIR/libarcadedb-VERSION-PLATFORM.tar.gz and prints its path.
# The archive holds one directory, libarcadedb-VERSION-PLATFORM/, with lib/ (libarcadedb and libarcadedb_core),
# include/arcadedb.h, LICENSE, NOTICE and the SBOM.
#
# Usage: scripts/package-release.sh VERSION LIBDIR SBOM OUTDIR
set -euo pipefail
version=${1:?usage: package-release.sh VERSION LIBDIR SBOM OUTDIR}
libdir=${2:?usage: package-release.sh VERSION LIBDIR SBOM OUTDIR}
sbom=${3:?usage: package-release.sh VERSION LIBDIR SBOM OUTDIR}
outdir=${4:?usage: package-release.sh VERSION LIBDIR SBOM OUTDIR}
ROOT=$(cd "$(dirname "$0")/.." && pwd)

die() { echo "package-release: $*" >&2; exit 1; }

case "$(uname -sm)" in
  "Linux x86_64") ext=so; platform=linux-x86_64 ;;
  "Linux aarch64") ext=so; platform=linux-aarch64 ;;
  "Darwin arm64") ext=dylib; platform=macos-arm64 ;;
  *) die "unsupported platform $(uname -sm): Linux x86_64, Linux aarch64 and macOS arm64 only" ;;
esac

for lib in libarcadedb libarcadedb_core; do
  [ -f "$libdir/$lib.$ext" ] || die "missing $lib.$ext in $libdir"
done
[ -f "$sbom" ] || die "missing SBOM $sbom"

name=libarcadedb-$version-$platform
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/$name/lib" "$stage/$name/include" "$outdir"
cp "$libdir/libarcadedb.$ext" "$libdir/libarcadedb_core.$ext" "$stage/$name/lib/"
cp "$ROOT/include/arcadedb.h" "$stage/$name/include/"
cp "$ROOT/LICENSE" "$ROOT/NOTICE" "$sbom" "$stage/$name/"

outdir=$(cd "$outdir" && pwd)
# no macOS extended attributes (._ files) in the archive
COPYFILE_DISABLE=1 tar -czf "$outdir/$name.tar.gz" -C "$stage" "$name"
echo "$outdir/$name.tar.gz"
