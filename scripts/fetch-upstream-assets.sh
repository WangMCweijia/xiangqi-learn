#!/usr/bin/env bash
# Fetch large assets (XQF manuals, opening book, NNUE weights) from the
# upstream chessfish tarball. These are excluded from git to keep the
# repo small; CI and local builds must run this before gradle.
#
# Usage: scripts/fetch-upstream-assets.sh [base_url]
#   CI (default): https://github.com/zfdang/chinese-chess-fish-android
#   Local (CN network): https://ghfast.top/https://github.com/zfdang/chinese-chess-fish-android
set -euo pipefail

BASE_URL="${1:-https://github.com/zfdang/chinese-chess-fish-android}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
UP="$ROOT/.upstream"
SRC="$UP/chinese-chess-fish-android-master"
TARBALL="$UP/upstream.tar.gz"

mkdir -p "$UP"

if [ ! -d "$SRC" ]; then
  echo "Downloading upstream tarball from $BASE_URL ..."
  curl -sL --retry 5 --retry-all-errors -o "$TARBALL" "$BASE_URL/archive/refs/heads/master.tar.gz"
  tar -xzf "$TARBALL" -C "$UP"
fi

mkdir -p "$ROOT/app/src/main/assets/pikafish" "$ROOT/棋谱"

[ -d "$ROOT/app/src/main/assets/XQF" ] || cp -r "$SRC/app/src/main/assets/XQF" "$ROOT/app/src/main/assets/XQF"
[ -d "$ROOT/app/src/main/assets/databases" ] || cp -r "$SRC/app/src/main/assets/databases" "$ROOT/app/src/main/assets/databases"
NNUE_SRC="$(ls "$SRC"/app/src/main/assets/pikafish/*.nnue 2>/dev/null | head -1 || true)"
if [ -n "$NNUE_SRC" ]; then
  NNUE_NAME="$(basename "$NNUE_SRC")"
  [ -f "$ROOT/app/src/main/assets/pikafish/$NNUE_NAME" ] || cp "$NNUE_SRC" "$ROOT/app/src/main/assets/pikafish/$NNUE_NAME"
fi
[ -d "$ROOT/棋谱/pgns" ] || cp -r "$SRC/棋谱/pgns" "$ROOT/棋谱/pgns"

echo "Large assets ready under $ROOT"
