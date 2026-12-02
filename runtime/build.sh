#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
project="$PWD"
arch="${1:?Choose aarch64, arm, i686 or x86_64}"
case "$arch" in
  aarch64) abi=arm64-v8a ;;
  arm) abi=armeabi-v7a ;;
  i686) abi=x86 ;;
  x86_64) abi=x86_64 ;;
  *) exit 2 ;;
esac
if [[ "${2:-}" == "--abi" ]]; then
  printf '%s\n' "$abi"
  exit 0
fi
read -r _ url revision < <(grep '^termux-packages ' runtime/upstreams.lock)
source_dir="$project/.runtime-build/termux-packages"
mkdir -p "$source_dir"
git -C "$source_dir" init -q
git -C "$source_dir" fetch --depth 1 "$url" "$revision"
git -C "$source_dir" checkout --force --detach FETCH_HEAD
test "$(git -C "$source_dir" rev-parse HEAD)" = "$revision"
cd "$source_dir"
export TERMUX_BUILDER_IMAGE_NAME=ghcr.io/termux/package-builder@sha256:8ccc8295d548427a202f81e798badf4a2b55193f91887c0cfa06ef5542da80aa
export CONTAINER_NAME="kynhost-${GITHUB_RUN_ID:-$$}-${GITHUB_RUN_ATTEMPT:-1}-$arch"
cleanup() { docker rm -f "$CONTAINER_NAME" >/dev/null 2>&1 || true; }
trap cleanup EXIT
sed -i 's/^TERMUX_APP__PACKAGE_NAME="com.termux"$/TERMUX_APP__PACKAGE_NAME="com.kynx.kynhost"/' scripts/properties.sh
prefix="$(bash -c '. scripts/properties.sh; printf "%s" "$TERMUX_PREFIX"')"
test "$prefix" = /data/data/com.kynx.kynhost/files/usr
# At the pinned revision the libbz2 recipe also installs bzip2, bzcat and bunzip2.
sed -i 's/PACKAGES+=("bzip2")/PACKAGES+=("libbz2")/' scripts/build-bootstraps.sh
sed -i "s#invisible-mirror.net/archives/dialog/dialog-#invisible-island.net/archives/dialog/dialog-#" packages/dialog/build.sh
# The libsrt v1.5.7 tag archive no longer matches the pinned Termux checksum.
# Pin the release commit and verify its archive with a fixed checksum.
sed -i \
  -e 's#^TERMUX_PKG_SRCURL=.*#TERMUX_PKG_SRCURL=https://github.com/Haivision/srt/archive/899348d8318eb9a3c5a5b6ec43c4a1114288773a.tar.gz#' \
  -e 's/^TERMUX_PKG_SHA256=.*/TERMUX_PKG_SHA256=82050d96a1a55d54b423fed4ad80ddb6f30b31bf33e317ffd6726c91ee9a6170/' \
  packages/libsrt/build.sh
./scripts/run-docker.sh ./scripts/build-bootstraps.sh --android10 --architectures "$arch" \
  --add nodejs-lts --add npm --add git --add bash --add openssl --add ffmpeg --add python \
  --add make --add libllvm --add util-linux
rm -rf "$project/app/src/main/jniLibs/$abi"
python3 "$project/runtime/package.py" "bootstrap-$arch.zip" "$abi" "$project/app/src/main"
