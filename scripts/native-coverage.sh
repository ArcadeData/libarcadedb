#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Runs the C smoke test and the C demo against the instrumented library and reports what they ran of the C ABI, in
# target/coverage: jacoco.xml (the Java classes) and cobertura.xml (shim.c). Prints a summary and the entry points that never ran.
# Build the library first, in the same checkout: COVERAGE=1 scripts/build-native.sh
# Needs perl, Java and gcovr. gcovr reads the gcov of the compiler that built shim.c: set GCOV when it is not "gcov".
# Usage: bash scripts/native-coverage.sh [LIBDIR]  (default target/coverage-lib)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
LIBDIR=${1:-$ROOT/target/coverage-lib}
BUILD=$ROOT/target/coverage-build # the build directory of the native-coverage profile
OUT=$ROOT/target/coverage
JAVA=java
if [ -n "${GRAALVM_HOME:-}" ]; then JAVA=$GRAALVM_HOME/bin/java; fi

die() { echo "native-coverage: $*" >&2; exit 1; }

[ -d "$LIBDIR" ] || die "$LIBDIR not found: run COVERAGE=1 scripts/build-native.sh first"
LIBDIR=$(cd "$LIBDIR" && pwd)
for f in "$BUILD/shim.gcno" "$BUILD/jacococli.jar" "$BUILD/generated-classes/jacoco"; do
  [ -e "$f" ] || die "$f not found: run COVERAGE=1 scripts/build-native.sh first"
done
command -v gcovr > /dev/null || die "gcovr not found: install it, for example with pipx install gcovr"

# no counters of an earlier run
rm -rf "$OUT"
rm -f "$BUILD/shim.gcda"
mkdir -p "$OUT"

# run NAME SCRIPT: runs the script of a program, which must leave its JaCoCo counters in NAME.exec
run() {
  ARCADEDB_COVERAGE_FILE="$OUT/$1.exec" bash "$2" "$LIBDIR" || die "$1 failed"
  [ -s "$OUT/$1.exec" ] || die "$1 wrote no coverage to $OUT/$1.exec: is $LIBDIR a COVERAGE=1 build?"
}
run smoke "$ROOT/scripts/run-c-smoke.sh"
run demo "$ROOT/examples/c/run.sh"
[ -s "$BUILD/shim.gcda" ] || die "the programs wrote no coverage of shim.c to $BUILD/shim.gcda"

# the original classes: JaCoCo cannot match the counters with the instrumented ones in $BUILD/classes
"$JAVA" -jar "$BUILD/jacococli.jar" report "$OUT/smoke.exec" "$OUT/demo.exec" --name libarcadedb \
  --classfiles "$BUILD/generated-classes/jacoco" --sourcefiles "$ROOT/src/main/java" --xml "$OUT/jacoco.xml"
# from the root, because gcovr reads a relative filter from the current directory
(cd "$ROOT" && gcovr --root . --filter 'src/main/c/shim\.c$' --cobertura "$OUT/cobertura.xml" "$BUILD")

echo
perl - "$OUT/cobertura.xml" "$OUT/jacoco.xml" "$ROOT/src/main/java/com/arcadedb/nativelib/entry/RawEntryPoints.java" << 'PERL'
use strict;
use warnings;

my ($cobertura, $jacoco, $source) = map { slurp($_) } @ARGV;
my $failed = 0;

sub slurp {
  my ($file) = @_;
  open(my $in, '<', $file) or die "native-coverage: cannot read $file: $!\n";
  local $/;
  return scalar <$in>;
}

# one row of the table; a file with no line run means that its instrumentation or its report is broken
sub row {
  my ($name, $lines, $all_lines, $branches, $all_branches) = @_;
  printf "%-20s lines %4d of %4d (%5.1f%%)   branches %4d of %4d (%5.1f%%)\n", $name, $lines, $all_lines,
    $all_lines ? 100 * $lines / $all_lines : 0, $branches, $all_branches, $all_branches ? 100 * $branches / $all_branches : 0;
  return if $lines > 0;
  print STDERR "native-coverage: the report has no coverage of $name\n";
  $failed = 1;
}

my ($root) = $cobertura =~ /<coverage\b([^>]*)>/;
my %shim = ($root // '') =~ /([\w-]+)="([^"]*)"/g;
row('shim.c', map { $shim{$_} // 0 } qw(lines-covered lines-valid branches-covered branches-valid));

for my $file (qw(RawEntryPoints.java CStrings.java)) {
  my $body = $jacoco =~ m{<sourcefile name="\Q$file\E">(.*?)</sourcefile>}s ? $1 : '';
  my %count = (LINE => [0, 0], BRANCH => [0, 0]);
  $count{$1} = [$2, $3] while $body =~ /<counter type="(\w+)" missed="(\d+)" covered="(\d+)"/g;
  row($file, map { ($_->[1], $_->[0] + $_->[1]) } @count{qw(LINE BRANCH)});
}

# the C name of each Java entry point
my %entry;
$entry{$2} = $1 while $source =~ /\@CEntryPoint\(name = "arcadedb__raw_(\w+)"\)\s+static \w+ (\w+)\(/g;
die "native-coverage: found only " . keys(%entry) . " entry points in RawEntryPoints.java\n" if keys(%entry) < 50;
my $class = $jacoco =~ m{<class name="com/arcadedb/nativelib/entry/RawEntryPoints"[^>]*>(.*?)</class>}s ? $1 : '';
my @never;
while ($class =~ m{<method name="(\w+)"[^>]*>(.*?)</method>}gs) {
  my ($method, $counters) = ($1, $2);
  push @never, "arcadedb_$entry{$method}" if $entry{$method} && $counters =~ /<counter type="METHOD" missed="1"/;
}
print "\nentry points that never ran:", (@never ? map("\n  $_", sort @never) : ' none'), "\n";
exit $failed;
PERL
echo "reports: $OUT/jacoco.xml $OUT/cobertura.xml"
