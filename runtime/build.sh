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
read -r _ url revision < <(grep '^termux-packages ' runtime/upstreams.lock)
source_dir="$project/.runtime-build/termux-packages"
mkdir -p "$source_dir"
git -C "$source_dir" init -q
git -C "$source_dir" fetch --depth 1 "$url" "$revision"
git -C "$source_dir" checkout --force --detach FETCH_HEAD
test "$(git -C "$source_dir" rev-parse HEAD)" = "$revision"
cd "$source_dir"
sed -i 's/^TERMUX_APP__PACKAGE_NAME="com.termux"$/TERMUX_APP__PACKAGE_NAME="com.kynx.kynhost"/' scripts/properties.sh
prefix="$(bash -c '. scripts/properties.sh; printf "%s" "$TERMUX_PREFIX"')"
test "$prefix" = /data/data/com.kynx.kynhost/files/usr
./scripts/run-docker.sh ./scripts/build-bootstraps.sh --android10 --architectures "$arch" \
  --add nodejs-lts --add npm --add git --add bash --add openssl --add ffmpeg --add python \
  --add make --add libllvm --add util-linux
python3 "$project/runtime/package.py" "bootstrap-$arch.zip" "$abi" "$project/app/src/main"
