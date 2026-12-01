#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
export GOTOOLCHAIN=local CGO_ENABLED=0 GOOS=linux GOARCH=amd64
expected="$(awk '$1 == "go" { print $2; exit }' go.mod)"
if [ "$(go env GOVERSION)" != "go$expected" ]; then
    printf 'Go %s is required\n' "$expected" >&2
    exit 1
fi
mkdir -p bin
go build -trimpath -o bin/gamepulse-agent ./cmd/agent
