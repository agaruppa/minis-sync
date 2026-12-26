#!/usr/bin/env bash
set -euo pipefail

RCLONE_SRC="${RCLONE_SRC:-$HOME/tools/rclone-src}"
GO_BIN="${GO_BIN:-$HOME/tools/go/bin/go}"
NDK_DIR="${NDK_DIR:-$HOME/tools/android-sdk/ndk/28.2.13676358}"
HOST_TAG="$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64"
if [ ! -d "$NDK_DIR/toolchains/llvm/prebuilt/$HOST_TAG" ]; then
  HOST_TAG="darwin-x86_64"
fi
CC_ARM64="$NDK_DIR/toolchains/llvm/prebuilt/$HOST_TAG/bin/aarch64-linux-android30-clang"

OUT_DIR="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUT_DIR"

echo "Building rclone for android/arm64 with $CC_ARM64 ..."
cd "$RCLONE_SRC"
CGO_ENABLED=1 \
GOOS=android \
GOARCH=arm64 \
CC="$CC_ARM64" \
"$GO_BIN" build \
  -tags "android,noselfupdate" \
  -trimpath \
  -ldflags="-s -w -X github.com/rclone/rclone/fs.VersionSuffix=-minis" \
  -o "$OUT_DIR/librclone.so" \
  .

ls -lh "$OUT_DIR/librclone.so"
file "$OUT_DIR/librclone.so"
