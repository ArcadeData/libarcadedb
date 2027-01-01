#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Packages the libraries of this platform into OUTDIR/libarcadedb-VERSION-PLATFORM.tar.gz (.zip on Windows) and prints its path.
# The archive holds one directory, libarcadedb-VERSION-PLATFORM/, with lib/ (libarcadedb and libarcadedb_core),
# include/arcadedb.h, LICENSE, NOTICE and the SBOM. On Windows the two DLLs are in bin/ and lib/ holds the import library.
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
  MINGW*" x86_64" | MSYS*" x86_64") ext=dll; platform=windows-x86_64 ;;
  *) die "unsupported platform $(uname -sm): Linux x86_64, Linux aarch64, macOS arm64 and Windows x86_64 only" ;;
esac

for lib in libarcadedb libarcadedb_core; do
  [ -f "$libdir/$lib.$ext" ] || die "missing $lib.$ext in $libdir"
done
# the entry point that only the native-coverage profile adds
if grep -a -q arcadedb__raw_coverage_dump "$libdir/libarcadedb_core.$ext"; then
  die "$libdir has a COVERAGE=1 build, which must not be released"
fi
[ -f "$sbom" ] || die "missing SBOM $sbom"

name=libarcadedb-$version-$platform
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/$name/lib" "$stage/$name/include" "$outdir"
if [ "$ext" = dll ]; then
  [ -f "$libdir/libarcadedb.lib" ] || die "missing libarcadedb.lib in $libdir"
  mkdir -p "$stage/$name/bin"
  cp "$libdir/libarcadedb.dll" "$libdir/libarcadedb_core.dll" "$stage/$name/bin/"
  cp "$libdir/libarcadedb.lib" "$stage/$name/lib/"
else
  cp "$libdir/libarcadedb.$ext" "$libdir/libarcadedb_core.$ext" "$stage/$name/lib/"
fi
cp "$ROOT/include/arcadedb.h" "$stage/$name/include/"
cp "$ROOT/LICENSE" "$ROOT/NOTICE" "$sbom" "$stage/$name/"

outdir=$(cd "$outdir" && pwd)
if [ "$ext" = dll ]; then
  archive=$outdir/$name.zip
  # 7z on the Windows runner, zip elsewhere
  if command -v 7z > /dev/null; then
    (cd "$stage" && 7z a -tzip -bd -bso0 "$archive" "$name")
  else
    (cd "$stage" && zip -q -r "$archive" "$name")
  fi
else
  archive=$outdir/$name.tar.gz
  # no macOS extended attributes (._ files) in the archive
  COPYFILE_DISABLE=1 tar -czf "$archive" -C "$stage" "$name"
fi
echo "$archive"
