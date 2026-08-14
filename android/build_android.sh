#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
TOOLS="$ROOT/.tools"
SDK="$TOOLS/android-sdk"
GRADLE="$TOOLS/gradle-8.13"
mkdir -p "$TOOLS"

if ! command -v java >/dev/null 2>&1; then
  echo "Java is required. On Ubuntu run: sudo apt install openjdk-17-jdk"
  exit 1
fi

# AGP 8.13.x requires Java 17. Java 21 also works for launching Gradle in common setups,
# but installing JDK 17 is the least surprising choice if the build complains.

if [[ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]]; then
  echo "[1/4] Downloading Android command-line tools..."
  ZIP="$TOOLS/cmdline-tools.zip"
  curl -L --fail -o "$ZIP" "https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip"
  rm -rf "$SDK/cmdline-tools"
  mkdir -p "$SDK/cmdline-tools/latest"
  TMP="$TOOLS/cmdline-unpack"
  rm -rf "$TMP" && mkdir -p "$TMP"
  unzip -q "$ZIP" -d "$TMP"
  mv "$TMP/cmdline-tools"/* "$SDK/cmdline-tools/latest/"
fi
SDKMANAGER="$SDK/cmdline-tools/latest/bin/sdkmanager"

export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"

echo "[2/4] Installing Android SDK packages..."
yes | "$SDKMANAGER" --licenses >/dev/null || true
"$SDKMANAGER" "platform-tools" "platforms;android-36" "build-tools;35.0.0"

if [[ ! -x "$GRADLE/bin/gradle" ]]; then
  echo "[3/4] Downloading Gradle 8.13..."
  curl -L --fail -o "$TOOLS/gradle.zip" "https://services.gradle.org/distributions/gradle-8.13-bin.zip"
  unzip -q "$TOOLS/gradle.zip" -d "$TOOLS"
fi

echo "[4/4] Building APK..."
cd "$ROOT"
"$GRADLE/bin/gradle" --no-daemon assembleDebug
mkdir -p "$ROOT/out"
cp "$ROOT/app/build/outputs/apk/debug/app-debug.apk" "$ROOT/out/CardPager-Companion.apk"
echo
echo "READY: $ROOT/out/CardPager-Companion.apk"
