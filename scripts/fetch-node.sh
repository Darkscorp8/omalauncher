#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SOURCE="${ASSISTANT_SOURCE:-$ROOT/../esp-assistant}"
[ -f "$SOURCE/crates/phone/Cargo.toml" ] || { echo "no assistant at $SOURCE: set ASSISTANT_SOURCE to its checkout" >&2; exit 1; }

ABI="${ABI:-arm64-v8a}"
case "$ABI" in
  arm64-v8a) TARGET=aarch64-linux-android ;;
  x86_64) TARGET=x86_64-linux-android ;;
  *) echo "no target for ABI $ABI" >&2; exit 1 ;;
esac

NDK_VERSION="$(sed -n 's/^NDK_VERSION=//p' "$ROOT/scripts/fetch-proot.sh")"
SDK="${ANDROID_HOME:-$(sed -n 's/^sdk\.dir=//p' "$ROOT/local.properties" 2>/dev/null | sed 's/\\\(.\)/\1/g')}"
NDK="$SDK/ndk/$NDK_VERSION"
[ -d "$NDK" ] || { echo "no NDK at $NDK; install ndk;$NDK_VERSION with sdkmanager" >&2; exit 1; }
TC="$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)"
PLATFORM="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar"
[ -f "$PLATFORM" ] || { echo "no Android platform in $SDK/platforms" >&2; exit 1; }
case "$(uname -s)" in
  MINGW* | MSYS* | CYGWIN*) CMD=.cmd EXE=.exe ;;
  *) CMD='' EXE='' ;;
esac
JDK="${JAVA_HOME:+$JAVA_HOME/bin/}"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
BUILT="${CARGO_TARGET_DIR:-$WORK/target}"

echo "building the node's library for $ABI from $SOURCE"
CLANG="$TC/${TARGET}29-clang$CMD"
NAME="${TARGET//-/_}"
(cd "$SOURCE" && env "CARGO_TARGET_${NAME^^}_LINKER=$CLANG" "CC_$NAME=$CLANG" "AR_$NAME=$TC/llvm-ar$EXE" CARGO_TARGET_DIR="$BUILT" \
  cargo build --release -p phone --target "$TARGET")

echo "building its Java side"
BTLEPLUG="$(cd "$SOURCE" && cargo metadata --format-version 1 |
  python3 -c 'import json, pathlib, sys; print(next(pathlib.Path(p["manifest_path"]).parent.as_posix() for p in json.load(sys.stdin)["packages"] if p["name"] == "btleplug"))')"
mkdir "$WORK/classes"
find "$BTLEPLUG/src/droidplug/java/src/main/java" -name '*.java' -print0 |
  xargs -0 "${JDK}javac" -nowarn -encoding utf-8 --release 11 -classpath "$PLATFORM" -d "$WORK/classes"
"${JDK}jar" --create --file "$WORK/assistant-node.jar" -C "$WORK/classes" .

OUT="$ROOT/app/src/main/jniLibs/$ABI"
mkdir -p "$OUT" "$ROOT/app/libs"
cp "$BUILT/$TARGET/release/libassistant_phone.so" "$OUT/"
"$TC/llvm-strip$EXE" "$OUT/libassistant_phone.so"
cp "$WORK/assistant-node.jar" "$ROOT/app/libs/"
shasum -a 256 "$ROOT/scripts/fetch-node.sh" | cut -d' ' -f1 >"$ROOT/app/libs/assistant-node.jar.source"
echo "built from the assistant at $(git -C "$SOURCE" describe --always --dirty)"
ls -l "$OUT/libassistant_phone.so" "$ROOT/app/libs/assistant-node.jar"
