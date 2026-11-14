// SPDX-License-Identifier: Apache-2.0
package main

import (
	"bytes"
	"os"
	"testing"
)

func TestHeaderMatchesRoot(t *testing.T) {
	local, err := os.ReadFile("include/arcadedb.h")
	if err != nil {
		t.Fatalf("examples/go/include/arcadedb.h differs from include/arcadedb.h: copy it (%v)", err)
	}
	root, err := os.ReadFile("../../include/arcadedb.h")
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(local, root) {
		t.Fatal("examples/go/include/arcadedb.h differs from include/arcadedb.h: copy it")
	}
}
