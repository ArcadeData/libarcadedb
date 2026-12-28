#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Builds the native library into OUTDIR (default target/lib):
#   libarcadedb_core.{so,dylib}  the GraalVM native image: the engine and the arcadedb__raw_* entry points
#   libarcadedb.{so,dylib}       the C shim: the public arcadedb_* API of include/arcadedb.h, linked against the core
# On Windows (Git Bash, with an MSVC environment) these are libarcadedb_core.dll and libarcadedb.dll, plus the import
# library libarcadedb.lib.
# The shim is a separate library because native-image exports only @CEntryPoint symbols from the image it links (it passes
# the linker an export list of exactly those: -exported_symbols_list on macOS, a --version-script with "local: *" on Linux),
# so shim symbols linked into the image would be hidden. This is the fallback of design spec section 5.3; see README.md.
#
# Usage: GRAALVM_HOME=/path/to/graalvm scripts/build-native.sh [OUTDIR] [extra maven arguments, e.g. -Darcadedb.version=...]
# Environment: XMX builder heap (default 14g: 8g ran out of memory compiling with 12 threads; with fewer threads,
# -H:NumberOfThreads=2, less is enough); NATIVE_IMAGE_OPTIONS is passed on after this script's own options.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
: "${GRAALVM_HOME:?set GRAALVM_HOME to the GraalVM CE 25.4.4.1.1 home}"
OUT=${1:-$ROOT/target/lib}
shift || true
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)
XMX=${XMX:-14g}

case "$(uname -s)" in
  Darwin)
    EXT=dylib
    # an @rpath install name, so the shim finds the core next to itself (-rpath @loader_path below)
    CORE_LINK="-H:NativeLinkerOption=-Wl,-install_name,@rpath/libarcadedb_core.dylib"
    SHIM_LINK=(-Wl,-rpath,@loader_path -Wl,-install_name,@rpath/libarcadedb.dylib)
    ;;
  Linux)
    EXT=so
    CORE_LINK="-H:NativeLinkerOption=-Wl,-soname,libarcadedb_core.so"
    SHIM_LINK=(-Wl,-rpath,'$ORIGIN' -Wl,-soname,libarcadedb.so -lpthread)
    ;;
  MINGW* | MSYS*)
    EXT=dll
    CORE_LINK=""
    # cl and mvn get D:/... paths: Git Bash's own path rewriting does not cover every option form
    ROOT_WIN=$(cygpath -m "$ROOT")
    OUT_WIN=$(cygpath -m "$OUT")
    ;;
  *)
    echo "unsupported platform $(uname -s): Linux, macOS and Windows only" >&2
    exit 1
    ;;
esac

# 1. the shim object first: it does not depend on the image, so a C error fails fast
mkdir -p "$ROOT/target"
# arm64 Linux kernels use 4K or 64K memory pages; an image built for 64K loads on both
if [ "$(uname -sm)" = "Linux aarch64" ]; then
  NATIVE_IMAGE_OPTIONS="-H:PageSize=65536${NATIVE_IMAGE_OPTIONS:+ $NATIVE_IMAGE_OPTIONS}"
fi
if [ "$EXT" = dll ]; then
  MSYS2_ARG_CONV_EXCL='*' cl -nologo -c -std:c11 -experimental:c11atomics -MD -O2 -W3 -WX -I"$ROOT_WIN/include" \
    -Fo"$ROOT_WIN/target/shim.obj" "$ROOT_WIN/src/main/c/shim.c"
else
  cc -std=c11 -Wall -Wextra -Werror -c -fPIC -O2 -I"$ROOT/include" "$ROOT/src/main/c/shim.c" -o "$ROOT/target/shim.o"
fi

# 2. the native image (slow: tens of minutes)
rm -f "$ROOT/target/libarcadedb_core.$EXT" "$OUT/libarcadedb_core.$EXT" "$OUT/libarcadedb.$EXT"
graal_bin=$GRAALVM_HOME/bin
# PATH is ':' separated, so a D:/... home has to be given as /d/...
if [ "$EXT" = dll ]; then graal_bin=$(cygpath -u "$graal_bin"); fi
export JAVA_HOME=$GRAALVM_HOME PATH=$graal_bin:$PATH
# CompilationExpirationPeriod: three times the default, the builder timed out compiling one method on a busy runner
export NATIVE_IMAGE_OPTIONS="-J-Xmx$XMX -H:CompilationExpirationPeriod=900 $CORE_LINK${NATIVE_IMAGE_OPTIONS:+ $NATIVE_IMAGE_OPTIONS}"
echo "building libarcadedb_core.$EXT (log: $OUT/build.log)"
build_image() {
  (cd "$ROOT" && mvn -B --no-transfer-progress -Pnative -DskipTests "$@" package) > "$OUT/build.log" 2>&1
}
built=0
build_image "$@" || built=$?
# retried once, and only for a compiler timeout, which is intermittent; any other failure is real
if [ "$built" -ne 0 ] && grep -a -q CompilationAlarm "$OUT/build.log"; then
  cp "$OUT/build.log" "$OUT/build.log.first"
  echo "the compiler timed out, building once more (first log: $OUT/build.log.first)" >&2
  if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::warning::native build retried after a compiler timeout"; fi
  built=0
  build_image "$@" || built=$?
fi
if [ "$built" -ne 0 ]; then
  tail -60 "$OUT/build.log" >&2
  echo "native image build failed, full log: $OUT/build.log" >&2
  exit 1
fi
grep -a -E -q 'PriorityForceInline.*native-image\.properties' "$OUT/build.log" ||
  echo "warning: the build log does not show native-image.properties being picked up" >&2
# with OUT=target the file is already in place, and cp refuses to copy a file onto itself
if [ "$OUT" != "$ROOT/target" ]; then cp "$ROOT/target/libarcadedb_core.$EXT" "$OUT/"; fi

# 3. the shim library, linked against the core
if [ "$EXT" = dll ]; then
  if [ "$OUT" != "$ROOT/target" ]; then cp "$ROOT/target/libarcadedb_core.lib" "$OUT/"; fi
  "$ROOT/scripts/gen-def.sh" "$ROOT/include/arcadedb.h" > "$ROOT/target/libarcadedb.def"
  MSYS2_ARG_CONV_EXCL='*' cl -nologo -LD -MD "$ROOT_WIN/target/shim.obj" -Fe"$OUT_WIN/libarcadedb.dll" -link \
    -DEF:"$ROOT_WIN/target/libarcadedb.def" -IMPLIB:"$OUT_WIN/libarcadedb.lib" "$OUT_WIN/libarcadedb_core.lib"
else
  cc -shared -o "$OUT/libarcadedb.$EXT" "$ROOT/target/shim.o" -L"$OUT" -larcadedb_core "${SHIM_LINK[@]}"
fi
echo "built $OUT/libarcadedb.$EXT and $OUT/libarcadedb_core.$EXT"
