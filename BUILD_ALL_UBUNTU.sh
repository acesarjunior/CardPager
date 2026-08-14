#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"

echo "=== CARDPAGER firmware v1.8.1 ==="
"$ROOT/cardputer/build_cardputer.sh"
echo
echo "=== CARDPAGER Android companion v1.8.1 ==="
"$ROOT/android/build_android.sh"

BIN="$ROOT/cardputer/out/CardPager-Cardputer-ADV.bin"
APK="$ROOT/android/out/CardPager-Companion.apk"
cp "$BIN" "$ROOT/cardputer/out/CardPager-Cardputer-ADV-v1.8.1.bin"
cp "$APK" "$ROOT/android/out/CardPager-Companion-v1.8.1.apk"

echo
echo "DONE"
echo "Firmware v1.8.1: $ROOT/cardputer/out/CardPager-Cardputer-ADV-v1.8.1.bin"
echo "APK v1.8.1:      $ROOT/android/out/CardPager-Companion-v1.8.1.apk"
