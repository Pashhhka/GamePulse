package main

import (
	"bytes"
	"testing"
)

func TestRunVersion(t *testing.T) {
	var stdout, stderr bytes.Buffer
	code := run([]string{"--version"}, &stdout, &stderr)
	if code != 0 || stdout.String() != "gamepulse-agent dev+unknown\n" || stderr.Len() != 0 {
		t.Fatalf("version: exit = %d, stdout = %q, stderr = %q", code, &stdout, &stderr)
	}
}

func TestRunRejectsUnknownFlag(t *testing.T) {
	var stdout, stderr bytes.Buffer
	code := run([]string{"--unknown"}, &stdout, &stderr)
	if code != 2 || stderr.Len() == 0 {
		t.Fatalf("unknown flag: exit = %d, stderr = %q", code, &stderr)
	}
}
