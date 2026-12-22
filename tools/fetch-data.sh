#!/usr/bin/env bash
# Скачивает настоящие данные для проверок: ближайший будний день, линии и пешеходную сеть.
set -euo pipefail
OUT="$1"; mkdir -p "$OUT"
BASE=https://github.com/vladico55-svg/homebus-data/releases/download
for i in 1 2 3 4 5 6; do
  D=$(TZ=Asia/Jerusalem date -d "+$i day" +%Y%m%d); W=$(date -d "$D" +%u)
  [ "$W" = 5 ] || [ "$W" = 6 ] && continue
  curl -fsSL --retry 5 "$BASE/data/merkaz-$D.hb.gz" -o "$OUT/merkaz-$D.hb.gz" && break
done
curl -fsSL --retry 5 "$BASE/data/merkaz-shapes.hb.gz" -o "$OUT/merkaz-shapes.hb.gz"
curl -fsSL --retry 5 "$BASE/map/walk.bin" -o "$OUT/walk.bin"
ls -la "$OUT"
