#!/bin/sh
# Owner: GHOST-NOTE (created 2026-12-30)
# Makes what a release needs, in dist/:  ./package.sh MODEL.gguf
# The Windows ZIP is made too when mingw-w64 is installed.
set -eu
cd "$(dirname "$0")"
VERSION=0.1.1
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

command -v x86_64-w64-mingw32-g++ >/dev/null || exit 0
WIN=engine/build-windows/bin
ZIP=melody-engine-$VERSION-windows-x64
cmake -S engine -B engine/build-windows -DPORTABLE=ON -DCMAKE_TOOLCHAIN_FILE="$PWD/engine/windows/mingw.cmake" >/dev/null
cmake --build engine/build-windows -j "${JOBS:-8}"
python3 - "$WIN" "$ZIP" <<'END'
import pathlib, sys, zipfile
build, name = pathlib.Path(sys.argv[1]), sys.argv[2]
model = next(l for l in open("install.sha256") if l.endswith(".gguf\n"))
with zipfile.ZipFile(f"dist/{name}.zip", "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr(f"{name}/model.sha256", model)
    for f in ["windows/install.cmd", "windows/install.ps1", "LICENSE", "NOTICE.md"]:
        z.write(f, f"{name}/{pathlib.Path(f).name}")
    for f in sorted(pathlib.Path("licenses").iterdir()):
        z.write(f, f"{name}/licenses/{f.name}")
    for f in sorted(build.iterdir()):
        if f.name != "melody-tests.exe":
            z.write(f, f"{name}/engine/{f.name}")
END
sha256sum "dist/$ZIP.zip"
