#!/usr/bin/env bash
set -euo pipefail

project="$(cd "$(dirname "$0")/.." && pwd)"
ref="$(sed -n 's/^THRONE_CORE_REF=//p' "$project/nb4a.properties")"
[[ "$ref" =~ ^[[:xdigit:]]{40}$ ]]
go version | grep -q 'go1\.27\.4 '
: "${ANDROID_HOME:?Set ANDROID_HOME to Android SDK}"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
export ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"
export ANDROID_NDK="$ANDROID_NDK_HOME"
test -d "$ANDROID_NDK_HOME"
echo "Android NDK: $ANDROID_NDK_HOME"

scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
checkout="${ALINK_THRONE_DIR:-$scratch/Throne}"
if [[ -z "${ALINK_THRONE_DIR:-}" ]]; then
    git init -q "$checkout"
    git -C "$checkout" fetch -q --depth 1 https://github.com/throneproj/Throne.git "$ref"
    git -C "$checkout" checkout -q --detach FETCH_HEAD
fi
test "$(git -C "$checkout" rev-parse HEAD)" = "$ref"
test -z "$(git -C "$checkout" status --porcelain)"

export GOBIN="$scratch/bin"
export PATH="$GOBIN:$PATH"
go install github.com/sagernet/gomobile/cmd/gomobile@v0.1.13 github.com/sagernet/gomobile/cmd/gobind@v0.1.13
(cd "$checkout" && DEST="$scratch" bash script/build_android.sh)
for abi in arm64-v8a armeabi-v7a x86_64; do
    unzip -Z1 "$scratch/ThroneCore.aar" "jni/$abi/libthrone.so" >/dev/null
done
install -d "$project/app/libs"
install -m 644 "$scratch/ThroneCore.aar" "$project/app/libs/ThroneCore.aar"

schema="$project/app/src/main/assets/schema/sing-box.json"
mkdir -p "$(dirname "$schema")"
tags="$(sed -n 's/^TAGS="\(.*\)"$/\1/p' "$checkout/script/build_android.sh")"
test -n "$tags"
(cd "$checkout/core" && CGO_ENABLED=0 go run -trimpath -ldflags=-checklinkname=0 \
    -tags "$tags,with_purego" ./cmd/schemagen -o "$scratch/sing-box.json")
install -m 644 "$scratch/sing-box.json" "$schema"
