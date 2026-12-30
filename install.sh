#!/bin/sh
# Owner: GHOST-NOTE (created 2026-12-30)
# Installs the note engine and its model for the Generate mod. No root, no Python. It deletes nothing.
#   ./install.sh                     download what is ready-made
#   ./install.sh --build             compile the engine here instead (needs git, cmake and a C++ compiler)
#   ./install.sh --own-model F.gguf  also offer a model of your own as "My melodies"
#   ./install.sh --from FOLDER       take the downloads from a folder
set -eu
VERSION=0.1.1
MODEL_VERSION=0.1.0    # the release that holds the model: it is large and seldom changes
REPO=Taikakim/patchbay-tools
ENGINE=melody-engine-$VERSION-linux-x64.tar.gz
MODEL=orpheus-melody-q8.gguf
HERE=$(cd "$(dirname "$0")" && pwd)
TO=${XDG_DATA_HOME:-$HOME/.local/share}/patchbay-tools
CONFIG=$HOME/.config/sao/note_generator.properties
BUILD= OWN= FROM=

fail() { echo "install.sh: $*" >&2; exit 1; }
while [ $# -gt 0 ]; do
  case $1 in
    --build) BUILD=1 ;;
    --own-model) [ $# -ge 2 ] || fail "--own-model needs a file"; [ -f "$2" ] || fail "no such file: $2"; OWN=$(realpath "$2"); shift ;;
    --from) [ $# -ge 2 ] || fail "--from needs a folder"; [ -d "$2" ] || fail "no such folder: $2"; FROM=$(realpath "$2"); shift ;;
    -h|--help) sed -n '3,7s/^# *//p' "$0"; exit 0 ;;
    *) fail "unknown option $1 (see --help)" ;;
  esac
  shift
done
[ "$(uname -s)-$(uname -m)" = Linux-x86_64 ] || [ -n "$BUILD" ] || fail "the ready-made engine is for Linux on x86-64; try --build"

# good NAME FILE: is FILE the release's NAME?
good() { [ -f "$2" ] && [ "$(sha256sum <"$2" | cut -d' ' -f1)" = "$(sed -n "s/  $1\$//p" "$HERE/install.sha256")" ]; }

# Puts a checked copy of the named file in $TO.
fetch() {
  if good "$1" "$TO/$1"; then echo "have $1"; return; fi
  release=$VERSION
  [ "$1" != "$MODEL" ] || release=$MODEL_VERSION
  part=$TO/$1-$release.part
  if [ -n "$FROM" ]; then
    cp "$FROM/$1" "$part"
  else
    echo "downloading $1"
    curl -fL --progress-bar -C - -o "$part" "https://github.com/$REPO/releases/download/v$release/$1" ||
      { command -v gh >/dev/null && echo "trying with gh" && gh release download "v$release" -R "$REPO" -p "$1" -O "$part" --clobber; } ||
      fail "could not download $1, see above. If it goes on failing, delete $part if it is there, and try again"
  fi
  good "$1" "$part" || fail "the download is damaged: delete $part and run this again"
  mv "$part" "$TO/$1"
}

BIN=$TO/engine-$VERSION
[ -z "$BUILD" ] || BIN=$BIN-local
mkdir -p "$BIN" "$(dirname "$CONFIG")"
if [ -n "$BUILD" ]; then
  [ -f "$HERE/engine/ggml/CMakeLists.txt" ] || git -C "$HERE" submodule update --init --depth 1
  cmake -S "$HERE/engine" -B "$HERE/build" >/dev/null
  nice cmake --build "$HERE/build" -j "$(nproc)" --target melody-engine
  cp --remove-destination "$HERE/build/melody-engine" "$BIN/"
else
  fetch "$ENGINE"
  tar -xzf "$TO/$ENGINE" -C "$BIN"
fi
fetch "$MODEL"

# One short melody each, to see that it works before anything points to it.
ASK='{"id":1,"task":"continue","tempo":120,"notes":[{"start":0,"length":0.5,"key":60,"velocity":0.8},{"start":0.5,"length":0.5,"key":63,"velocity":0.8}],"key":null,"in_key":false,"length_beats":4,"takes":1,"variety":50,"max_jump":null,"range":null,"shape":"free","seed":1}'
try() {
  printf '%s\n' "$ASK" | "$BIN/melody-engine" --model "$1" 2>"$TO/test.log" | grep -q '"notes"' ||
    fail "the engine wrote no melody with $1; see $TO/test.log"
}
try "$TO/$MODEL"
[ -z "$OWN" ] || try "$OWN"

# Other lines of the config stay as they are.
touch "$CONFIG"
set_line() { { grep -v "^$1=" "$CONFIG" || true; echo "$1=$2"; } >"$CONFIG.new"; cat "$CONFIG.new" >"$CONFIG"; }
set_line program "$BIN/melody-engine"
set_line model "$TO/$MODEL"
[ -z "$OWN" ] || set_line own_model "$OWN"
echo "The note engine works. Next: add the mod in Patchbay (see README.md)."
