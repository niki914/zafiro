#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
VARIANT="${1:-debug}"

case "$VARIANT" in
  debug|Debug)
    TASK=":shared-apple:assembleZafiroCoreDebugXCFramework"
    OUT_DIR="$ROOT_DIR/shared-apple/build/XCFrameworks/debug/ZafiroCore.xcframework"
    ;;
  release|Release)
    TASK=":shared-apple:assembleZafiroCoreReleaseXCFramework"
    OUT_DIR="$ROOT_DIR/shared-apple/build/XCFrameworks/release/ZafiroCore.xcframework"
    ;;
  *)
    echo "Usage: $0 [debug|release]" >&2
    exit 2
    ;;
esac

cd "$ROOT_DIR"
./gradlew "$TASK"
echo "XCFramework ready at: $OUT_DIR"
if [[ "$VARIANT" == "release" || "$VARIANT" == "Release" ]]; then
  echo "Note: shared-apple/Package.swift currently links build/XCFrameworks/debug/ZafiroCore.xcframework; update Package.swift when archiving Release."
fi
