#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests what examples/c/run.sh fails on under valgrind. Runs a copy of the script in a temporary root with a stand-in cc,
# uname and valgrind.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/bin" "$TMP/lib" "$TMP/root/examples/c"
cp "$ROOT/examples/c/run.sh" "$TMP/root/examples/c/"

cat > "$TMP/bin/cc" << 'CC'
#!/usr/bin/env bash
while [ $# -gt 0 ]; do [ "$1" = -o ] && : > "$2"; shift; done
CC
cat > "$TMP/bin/uname" << 'UNAME'
#!/usr/bin/env bash
case "$1" in -s) echo Linux ;; -m) echo "$MACHINE" ;; esac
UNAME
# a run with $ERRORS memory errors and $LOST bytes definitely lost, reported as valgrind does: the exit status is
# --error-exitcode when there is an error to report and the option is given, otherwise the program's own
cat > "$TMP/bin/valgrind" << 'VG'
#!/usr/bin/env bash
code=0 log=/dev/stderr
for a in "$@"; do
  case "$a" in
    --error-exitcode=*) code=${a#*=} ;;
    --log-file=*) log=${a#*=} ;;
  esac
done
echo "==1==    definitely lost: $LOST bytes in $((LOST > 0)) blocks" > "$log"
echo "==1== ERROR SUMMARY: $ERRORS errors from $ERRORS contexts" >> "$log"
if [ $((ERRORS + LOST)) -gt 0 ] && [ "$code" -ne 0 ]; then exit "$code"; fi
VG
chmod +x "$TMP/bin/cc" "$TMP/bin/uname" "$TMP/bin/valgrind"

# leak NAME WANT_EXIT MACHINE ERRORS LOST
leak() {
  local out rc
  out=$(PATH="$TMP/bin:$PATH" MACHINE=$3 ERRORS=$4 LOST=$5 LEAK_CHECK=1 bash "$TMP/root/examples/c/run.sh" "$TMP/lib" 2>&1)
  rc=$?
  if { [ "$2" -eq 0 ] && [ "$rc" -eq 0 ]; } || { [ "$2" -ne 0 ] && [ "$rc" -ne 0 ]; }; then pass "$1"; else fail "$1" "exit $rc: $out"; fi
}

leak arm64_ignores_stack_errors 0 aarch64 74631 0
leak arm64_fails_on_a_leak 1 aarch64 0 8
leak x86_64_fails_on_an_error 1 x86_64 1 0
leak x86_64_passes_when_clean 0 x86_64 0 0
finish
