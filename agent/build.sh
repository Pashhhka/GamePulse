#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
export GOTOOLCHAIN=local CGO_ENABLED=0 GOOS=linux GOARCH=amd64
expected="$(awk '$1 == "go" { print $2; exit }' go.mod)"
if [ "$(go env GOVERSION)" != "go$expected" ]; then
    printf 'Go %s is required\n' "$expected" >&2
    exit 1
fi

version=dev+unknown
if revision="$(git rev-parse --short=12 HEAD 2>/dev/null)"; then
    version="dev+g$revision"
    # Windows and WSL can use different Git defaults for the same checkout.
    if changes="$(git -c core.autocrlf=input status --porcelain --untracked-files=no)" && [ -z "$changes" ]; then
        tag="$(git describe --tags --exact-match --match 'v[0-9]*' HEAD 2>/dev/null || true)"
        if printf '%s\n' "$tag" | grep -Eq '^v[0-9]+\.[0-9]+\.[0-9]+$'; then
            version="$tag"
        fi
    else
        version="$version.dirty"
    fi
fi

mkdir -p bin
go build -trimpath -ldflags "-X main.version=$version" -o bin/gamepulse-agent ./cmd/agent
