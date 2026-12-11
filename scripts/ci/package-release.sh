#!/usr/bin/env bash
set -euo pipefail

VERSION_NAME=""
ABI=""
SKIP_VERIFY=0
for arg in "$@"; do
  case "$arg" in
    --skip-verify) SKIP_VERIFY=1 ;;
    *)
      if [[ -z "$VERSION_NAME" ]]; then
        VERSION_NAME="$arg"
      elif [[ -z "$ABI" ]]; then
        ABI="$arg"
      fi
      ;;
  esac
done

: "${VERSION_NAME:?usage: package-release.sh <version-name> [abi] [--skip-verify]}"
ABI="${ABI:-arm64-v8a}"
APK_IN="app/build/outputs/apk/release/app-release.apk"
DIST_DIR="dist"
APK_OUT_NAME="Harmony-v${VERSION_NAME}-${ABI}.apk"
# Mornye's Rust download runtime; UniFFI reaches it through JNA's dispatcher.
BACKEND_LIBRARIES="libmornye_mobile.so libjnidispatch.so"

# Mornye builds its Android runtime for ARM only, so there is no x86_64 APK.
case "$ABI" in
  arm64-v8a) ;;
  *)
    echo "ERROR: unsupported release ABI: $ABI" >&2
    exit 5
    ;;
esac

APK_OUT="$DIST_DIR/$APK_OUT_NAME"

if [[ ! -f "$APK_IN" ]]; then
  echo "ERROR: release APK not found at $APK_IN" >&2
  exit 2
fi

# Direct FFmpeg is launched from nativeLibraryDir. An APK missing its shared
# C++ runtime or either archive must never be published as a working FLAC build.
for LIBRARY in $BACKEND_LIBRARIES libffmpeg.so libffmpeg.zip.so libpython.zip.so libc++_shared.so; do
  if ! unzip -t "$APK_IN" "lib/$ABI/$LIBRARY" >/dev/null; then
    echo "ERROR: required FLAC runtime missing/corrupt for $ABI: $LIBRARY" >&2
    exit 6
  fi
done

# The YouTube converter's downloader creates commons-compress classes by
# reflection. If R8 renamed them, the keep rules in app/proguard-rules.pro were
# lost and yt-dlp can't start on phones ("class X is not a concrete class").
for CLASS in com/yausername/youtubedl_android/YoutubeDL org/apache/commons/compress/archivers/zip/AsiExtraField; do
  if ! unzip -p "$APK_IN" 'classes*.dex' | LC_ALL=C grep -acF "L$CLASS;" >/dev/null; then
    echo "ERROR: $CLASS was renamed or removed by R8; check the youtubedl-android keep rules" >&2
    exit 7
  fi
done

mkdir -p "$DIST_DIR"
cp "$APK_IN" "$APK_OUT"
(cd "$DIST_DIR" && sha256sum Harmony-v"${VERSION_NAME}"-*.apk) > "$DIST_DIR/SHA256SUMS.txt"

if [[ "$SKIP_VERIFY" -eq 0 ]]; then
  SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [[ -z "$SDK_ROOT" ]]; then
    echo "ERROR: ANDROID_HOME (or ANDROID_SDK_ROOT) must be set to verify APK signature and 16 KB alignment (pass --skip-verify to bypass)" >&2
    exit 8
  fi
  APKSIGNER="$(find "$SDK_ROOT/build-tools" -maxdepth 2 -type f -name apksigner 2>/dev/null | sort -V | tail -n1 || true)"
  ZIPALIGN="$(find "$SDK_ROOT/build-tools" -maxdepth 2 -type f -name zipalign 2>/dev/null | sort -V | tail -n1 || true)"
  if [[ -n "$APKSIGNER" ]]; then
    "$APKSIGNER" verify --verbose --print-certs "$APK_OUT" | tee "$DIST_DIR/APK-SIGNATURE.txt"
  else
    echo "ERROR: apksigner was not found under $SDK_ROOT/build-tools" >&2
    exit 3
  fi
  if [[ -n "$ZIPALIGN" ]]; then
    "$ZIPALIGN" -c -P 16 -v 4 "$APK_OUT"
  else
    echo "ERROR: zipalign was not found under $SDK_ROOT/build-tools" >&2
    exit 4
  fi
fi

cat "$DIST_DIR/SHA256SUMS.txt"
