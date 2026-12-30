#!/bin/sh
# Owner: GHOST-NOTE (created 2026-12-30)
# Makes what a release needs, in dist/:  ./package.sh MODEL.gguf
set -eu
cd "$(dirname "$0")"
VERSION=0.1.0
BIN=engine/build-portable/bin
mkdir -p dist
cmake -S engine -B engine/build-portable -DPORTABLE=ON >/dev/null
cmake --build engine/build-portable -j "${JOBS:-8}"
"$BIN/melody-tests"
tar --owner=0 --group=0 --sort=name --exclude=melody-tests --transform='s,^\./,,' \
  -czf "dist/melody-engine-$VERSION-linux-x64.tar.gz" LICENSE NOTICE.md licenses -C "$BIN" .
[ "$1" -ef dist/orpheus-melody-q8.gguf ] || cp "$1" dist/orpheus-melody-q8.gguf
(cd dist && sha256sum "melody-engine-$VERSION-linux-x64.tar.gz" orpheus-melody-q8.gguf) >install.sha256
cat install.sha256
