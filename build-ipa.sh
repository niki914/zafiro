#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT_DIR"

CONFIG="Debug"
KMP_VARIANT="debug"
REBUILD_KMP=false
CLEAN_BUILD=false
OUT_IPA=""

usage() {
  cat <<'EOF'
Usage: ./build-ipa.sh [debug|release] [options]

Options:
  --rebuild-kmp        Rebuild ZafiroCore.xcframework via Gradle before xcodebuild
  --clean              Remove appleApp/build/DerivedData before building
  -o, --output <path>  Output IPA path (default: appleApp/build/Zafiro-<Config>.ipa)
  -h, --help           Show this help
EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    debug|Debug)
      CONFIG="Debug"
      KMP_VARIANT="debug"
      ;;
    release|Release)
      CONFIG="Release"
      KMP_VARIANT="release"
      ;;
    --rebuild-kmp)
      REBUILD_KMP=true
      ;;
    --clean)
      CLEAN_BUILD=true
      ;;
    -o|--output)
      if [ "$#" -lt 2 ]; then
        echo "Error: --output requires a path" >&2
        exit 2
      fi
      OUT_IPA="$2"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Error: Unknown argument '$1'" >&2
      usage >&2
      exit 2
      ;;
  esac
  shift
done

BUILD_ROOT="$ROOT_DIR/appleApp/build"
DERIVED_DATA="$BUILD_ROOT/DerivedData"
SPM_CACHE="$BUILD_ROOT/SourcePackages"
LINKED_XCFRAMEWORK="$ROOT_DIR/shared-apple/build/XCFrameworks/debug/ZafiroCore.xcframework"
VARIANT_XCFRAMEWORK="$ROOT_DIR/shared-apple/build/XCFrameworks/$KMP_VARIANT/ZafiroCore.xcframework"
VARIANT_STAMP="$ROOT_DIR/shared-apple/build/XCFrameworks/.build-ipa-variant"

if [ -z "$OUT_IPA" ]; then
  OUT_IPA="$BUILD_ROOT/Zafiro-${CONFIG}.ipa"
elif [[ "$OUT_IPA" != /* ]]; then
  OUT_IPA="$ROOT_DIR/$OUT_IPA"
fi

echo "================================================="
echo " Zafiro iOS IPA Builder"
echo " Configuration : $CONFIG"
echo " Rebuild KMP   : $REBUILD_KMP"
echo " Output IPA    : $OUT_IPA"
echo "================================================="

if [ "$REBUILD_KMP" = true ] || [ ! -d "$LINKED_XCFRAMEWORK" ] || [ "$(cat "$VARIANT_STAMP" 2>/dev/null || true)" != "$KMP_VARIANT" ]; then
  echo "==> [1/3] Building ZafiroCore.xcframework ($KMP_VARIANT)..."
  bash "$ROOT_DIR/scripts/build-apple-xcframework.sh" "$KMP_VARIANT"
  # WHY: shared-apple/Package.swift links the debug XCFramework path for all configurations; sync the selected variant there and stamp it so a cached wrong-variant framework is never silently reused.
  if [ "$KMP_VARIANT" != "debug" ]; then
    rm -rf "$LINKED_XCFRAMEWORK"
    ditto "$VARIANT_XCFRAMEWORK" "$LINKED_XCFRAMEWORK"
  fi
  printf '%s' "$KMP_VARIANT" > "$VARIANT_STAMP"
else
  echo "==> [1/3] Reusing cached ZafiroCore.xcframework ($KMP_VARIANT) (pass --rebuild-kmp if Kotlin changed)"
fi

if [ "$CLEAN_BUILD" = true ]; then
  rm -rf "$DERIVED_DATA"
fi

mkdir -p "$BUILD_ROOT"

XCODE_ARGS=(
  -project "$ROOT_DIR/appleApp/Zafiro.xcodeproj"
  -scheme Zafiro
  -configuration "$CONFIG"
  -destination "generic/platform=iOS"
  -derivedDataPath "$DERIVED_DATA"
  -clonedSourcePackagesDirPath "$SPM_CACHE"
  CODE_SIGNING_ALLOWED=NO
)

if [ -d "$SPM_CACHE/repositories" ] || [ -d "$SPM_CACHE/checkouts" ]; then
  # WHY: Skip redundant SPM network resolution when local package cache is already populated.
  XCODE_ARGS+=(-disableAutomaticPackageResolution)
fi

echo "==> [2/3] Building Zafiro.app ($CONFIG / iOS)..."
xcodebuild "${XCODE_ARGS[@]}" build

APP_PATH="$DERIVED_DATA/Build/Products/${CONFIG}-iphoneos/Zafiro.app"
if [ ! -d "$APP_PATH" ]; then
  echo "Error: Built app not found at '$APP_PATH'" >&2
  exit 1
fi

echo "==> [3/3] Packaging IPA..."
STAGING_DIR="$(mktemp -d)"
trap 'rm -rf "$STAGING_DIR"' EXIT

mkdir -p "$STAGING_DIR/Payload" "$(dirname "$OUT_IPA")"
ditto "$APP_PATH" "$STAGING_DIR/Payload/Zafiro.app"
rm -rf "$STAGING_DIR/Payload/Zafiro.app/_CodeSignature"
rm -f "$OUT_IPA"

(
  cd "$STAGING_DIR"
  zip -qry "$OUT_IPA" Payload
)

IPA_SIZE="$(du -h "$OUT_IPA" | awk '{print $1}')"
echo "================================================="
echo " IPA ready: $OUT_IPA ($IPA_SIZE)"
echo "================================================="
