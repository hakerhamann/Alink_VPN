#!/usr/bin/env bash
set -euo pipefail

project="$(cd "$(dirname "$0")/.." && pwd)"
output="$(realpath -m "${1:?Specify a source archive path}")"
revision="$(git -C "$project" rev-parse --verify "${2:-HEAD}^{commit}")"
ref="$(git -C "$project" show "$revision:nb4a.properties" | sed -n 's/^THRONE_CORE_REF=//p')"
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT

mkdir "$scratch/sources"
git -C "$project" archive --prefix=alink-android/ "$revision" -- . ':(exclude)docs/design' | tar -x -C "$scratch/sources"
checkout="${ALINK_THRONE_DIR:-$scratch/Throne}"
if [[ -z "${ALINK_THRONE_DIR:-}" ]]; then
    git init -q "$checkout"
    git -C "$checkout" fetch -q --depth 1 https://github.com/throneproj/Throne.git "$ref"
fi
git -C "$checkout" archive --prefix=Throne/ "$ref" | tar -x -C "$scratch/sources"
mkdir -p "$(dirname "$output")"
mtime="$(git -C "$project" show -s --format=%ct "$revision")"
tar --sort=name --owner=0 --group=0 --numeric-owner --mtime="@$mtime" -C "$scratch/sources" -cf - . |
    gzip -n > "$output"
