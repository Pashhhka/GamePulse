#!/bin/sh
set -eu

dd if=/dev/zero of="${RUNTIME_DIRECTORY:?}/fixture-memory" bs=1M count=8 status=none

while :; do
    timeout 0.4s sh -c 'while :; do :; done' || test "$?" -eq 124
    sleep 0.6
done
