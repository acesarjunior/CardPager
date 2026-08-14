#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd -P)"
TOOLS="$ROOT/.tools"
mkdir -p "$TOOLS/bin" "$ROOT/out"

if [[ ! -x "$TOOLS/bin/arduino-cli" ]]; then
  echo "[1/5] Installing Arduino CLI locally..."
  BINDIR="$TOOLS/bin" curl -fsSL https://raw.githubusercontent.com/arduino/arduino-cli/master/install.sh | BINDIR="$TOOLS/bin" sh
else
  echo "[1/5] Arduino CLI already available"
fi
CLI="$TOOLS/bin/arduino-cli"
URL="https://static-cdn.m5stack.com/resource/arduino/package_m5stack_index.json"

export ARDUINO_DIRECTORIES_DATA="$TOOLS/arduino-data"
export ARDUINO_DIRECTORIES_DOWNLOADS="$TOOLS/arduino-downloads"
export ARDUINO_DIRECTORIES_USER="$TOOLS/arduino-user"
mkdir -p "$ARDUINO_DIRECTORIES_DATA" "$ARDUINO_DIRECTORIES_DOWNLOADS" "$ARDUINO_DIRECTORIES_USER"

CFG="$TOOLS/arduino-cli.yaml"
"$CLI" config init --overwrite --dest-file "$CFG" >/dev/null
"$CLI" config set --config-file "$CFG" directories.data "$TOOLS/arduino-data"
"$CLI" config set --config-file "$CFG" directories.downloads "$TOOLS/arduino-downloads"
"$CLI" config set --config-file "$CFG" directories.user "$TOOLS/arduino-user"
"$CLI" config add --config-file "$CFG" board_manager.additional_urls "$URL"

CORE_DIR="$TOOLS/arduino-data/packages/m5stack/hardware/esp32/3.2.5"
if [[ -d "$CORE_DIR" ]]; then
  echo "[2/5] M5Stack board core 3.2.5 already present - skipping network install"
else
  echo "[2/5] Installing M5Stack board core..."
  "$CLI" core update-index --config-file "$CFG"
  "$CLI" core install m5stack:esp32@3.2.5 --config-file "$CFG"
fi

LIBROOT="$TOOLS/arduino-user/libraries"
echo "[3/5] Checking libraries..."
if [[ ! -d "$LIBROOT/M5Cardputer" ]]; then
  "$CLI" lib install "M5Cardputer@1.1.1" --config-file "$CFG"
else
  echo "M5Cardputer already present"
fi
if [[ ! -d "$LIBROOT/ArduinoJson" ]]; then
  "$CLI" lib install "ArduinoJson@7.4.3" --config-file "$CFG"
else
  echo "ArduinoJson already present"
fi

echo "[4/5] Compiling CardPager v1.8.0 for Cardputer/ADV..."
rm -rf "$ROOT/out"/*
"$CLI" compile \
  --config-file "$CFG" \
  --fqbn m5stack:esp32:m5stack_cardputer \
  --output-dir "$ROOT/out" \
  "$ROOT/CardPager"

echo "[5/5] Done."
BIN=$(find "$ROOT/out" -maxdepth 1 -type f -name '*.ino.bin' | head -n1 || true)
if [[ -z "$BIN" ]]; then
  echo "Build succeeded but app .bin was not found in $ROOT/out" >&2
  exit 1
fi
cp "$BIN" "$ROOT/out/CardPager-Cardputer-ADV.bin"
echo "READY: $ROOT/out/CardPager-Cardputer-ADV.bin"
