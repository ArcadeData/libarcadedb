#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015,SC2016  # pass never fails, so A && pass || fail is an if/else; $VERSION is matched literally
# Tests that the README quickstart stays true after the next release.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
quickstart=$(sed -n '/^## Quickstart/,/^## Supported platforms/p' "$ROOT/README.md")
[ -n "$quickstart" ] && pass found_quickstart || fail found_quickstart "no Quickstart section"

stale=$(grep -E '^(set )?VERSION=[0-9]' <<< "$quickstart")
[ -z "$stale" ] && pass no_pinned_version || fail no_pinned_version "$stale"
# the demo source has to match the header and libraries of the release it is compiled against
grep -qF 'git clone --depth 1 --branch "$VERSION"' <<< "$quickstart" && pass posix_clone_is_release || fail posix_clone_is_release "clone is not at \$VERSION"
grep -qF 'git clone --depth 1 --branch %VERSION%' <<< "$quickstart" && pass windows_clone_is_release || fail windows_clone_is_release "clone is not at %VERSION%"
grep -qF 'certutil -hashfile' <<< "$quickstart" && pass windows_checks_sum || fail windows_checks_sum "no checksum step for Windows"
finish
