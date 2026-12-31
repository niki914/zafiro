#!/usr/bin/env bash

set -euo pipefail

REPO_ROOT="$(git rev-parse --show-toplevel)"
cd "$REPO_ROOT"

SKILL_DIR="$REPO_ROOT/.agents/skills/release-new-version"
MAIN_REPO="niki914/zafiro"
XPOSED_REPO="Xposed-Modules-Repo/com.niki914.zafiro"
PBXPROJ="appleApp/Zafiro.xcodeproj/project.pbxproj"

if [ "$#" -lt 3 ]; then
  echo "Usage: $0 <version_code> <version_name> <notes_file> [--xposed] [--no-ios] [--dry-run]" >&2
  exit 1
fi

VERSION_CODE="$1"
VERSION_NAME="$2"
NOTES_FILE="$3"
shift 3

PUBLISH_XPOSED=false
INCLUDE_IOS=true
DRY_RUN=false
for arg in "$@"; do
  case "$arg" in
    --xposed) PUBLISH_XPOSED=true ;;
    --no-ios) INCLUDE_IOS=false ;;
    --dry-run) DRY_RUN=true ;;
    *)
      echo "Error: Unknown argument '$arg'" >&2
      exit 1
      ;;
  esac
done

if [ ! -f "$NOTES_FILE" ]; then
  echo "Error: Notes file '$NOTES_FILE' not found!" >&2
  exit 1
fi

# WHY: versionName is the human-facing date (2.<YY>.<MMDD>); versionCode is the machine-facing monotonic counter. Formats are enforced here so the naming convention cannot drift between Android and iOS.
if ! [[ "$VERSION_NAME" =~ ^2\.[0-9]{2}\.(0[1-9]|1[0-2])(0[1-9]|[12][0-9]|3[01])$ ]]; then
  echo "Error: version name '$VERSION_NAME' must match 2.<YY>.<MMDD> (e.g. 2.27.0101)" >&2
  exit 1
fi
if ! [[ "$VERSION_CODE" =~ ^[0-9]+$ ]]; then
  echo "Error: version code '$VERSION_CODE' must be a positive integer" >&2
  exit 1
fi
CURRENT_CODE=$(sed -n -E 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([0-9]+).*/\1/p' app/build.gradle.kts | head -n 1)
if [ -z "$CURRENT_CODE" ] || [ "$VERSION_CODE" -ne $((CURRENT_CODE + 1)) ]; then
  echo "Error: version code must be currentCode + 1 ($CURRENT_CODE + 1 = $((CURRENT_CODE + 1))), got $VERSION_CODE" >&2
  exit 1
fi

TAG_NAME="v${VERSION_CODE}-${VERSION_NAME}"
XPOSED_TAG="${VERSION_CODE}-${VERSION_NAME}"
RELEASE_TITLE="Release - ${VERSION_NAME}"
IPA_PATH="$REPO_ROOT/appleApp/build/zafiro-release.ipa"

echo "================================================="
echo " Zafiro Automated Release Execution"
echo " Version: ${VERSION_NAME} (code: ${VERSION_CODE})"
echo " Main Tag: ${TAG_NAME}"
echo " iOS IPA: $([ "$INCLUDE_IOS" = true ] && echo yes || echo skipped)"
if [ "$PUBLISH_XPOSED" = true ]; then
  echo " Xposed Tag: ${XPOSED_TAG} (${XPOSED_REPO})"
fi
if [ "$DRY_RUN" = true ]; then
  echo " DRY RUN: no files will be modified, nothing will be pushed or uploaded"
fi
echo "================================================="

dirty_files=$(git status --porcelain | grep -vE 'app/build\.gradle\.kts|appleApp/Zafiro\.xcodeproj/project\.pbxproj|README.*\.md|\.agents/skills/release-new-version|build-ipa\.sh' || true)
if [ -n "$dirty_files" ]; then
  echo "Error: Unexpected tracked or untracked changes outside release scope:" >&2
  echo "$dirty_files" >&2
  exit 1
fi

if [ "$DRY_RUN" = true ]; then
  DRY_DIR=$(mktemp -d -t zafiro-release-dryrun-XXXXXX)
  trap 'rm -rf "$DRY_DIR"' EXIT
  cp app/build.gradle.kts "$DRY_DIR/build.gradle.kts"
  cp "$PBXPROJ" "$DRY_DIR/project.pbxproj"
  sed -i.bak -E \
    -e "s/(versionCode[[:space:]]*=[[:space:]]*)[0-9]+/\1${VERSION_CODE}/" \
    -e "s/(versionName[[:space:]]*=[[:space:]]*)\"[^\"]+\"/\1\"${VERSION_NAME}\"/" \
    "$DRY_DIR/build.gradle.kts"
  sed -i.bak -E \
    -e "s/MARKETING_VERSION = [^;]+;/MARKETING_VERSION = ${VERSION_NAME};/" \
    -e "s/CURRENT_PROJECT_VERSION = [0-9]+;/CURRENT_PROJECT_VERSION = ${VERSION_CODE};/" \
    "$DRY_DIR/project.pbxproj"
  rm -f "$DRY_DIR"/*.bak
  grep -q "versionCode = ${VERSION_CODE}" "$DRY_DIR/build.gradle.kts" &&
    grep -q "versionName = \"${VERSION_NAME}\"" "$DRY_DIR/build.gradle.kts" || {
      echo "Error: Dry-run gradle version bump failed!" >&2; exit 1; }
  [ "$(grep -c "MARKETING_VERSION = ${VERSION_NAME};" "$DRY_DIR/project.pbxproj")" = "2" ] &&
    [ "$(grep -c "CURRENT_PROJECT_VERSION = ${VERSION_CODE};" "$DRY_DIR/project.pbxproj")" = "2" ] || {
      echo "Error: Dry-run pbxproj version bump failed (expected 2 MARKETING_VERSION and 2 CURRENT_PROJECT_VERSION)!" >&2; exit 1; }
  echo "Dry-run version edits OK (temp copies): gradle + both pbxproj configurations."

  if [ "$INCLUDE_IOS" = true ]; then
    command -v xcodebuild >/dev/null 2>&1 || { echo "Error: xcodebuild not found, cannot build the iOS IPA on this Mac" >&2; exit 1; }
    [ -x "$REPO_ROOT/build-ipa.sh" ] || { echo "Error: build-ipa.sh not executable" >&2; exit 1; }
  fi

  echo "==> Dry-run plan:"
  echo "  [1/8] bash .agents/skills/release-new-version/scripts/update-code-badge.sh"
  echo "  [2/8] Bump versionCode/versionName in app/build.gradle.kts; MARKETING_VERSION/CURRENT_PROJECT_VERSION in $PBXPROJ"
  echo "  [3/8] Commit 'release: bump to ${VERSION_NAME}' (incl. pbxproj, READMEs, skill dir, build-ipa.sh) and push origin main"
  echo "  [4/8] Tag ${TAG_NAME} and push origin"
  echo "  [5/8] Watch GitHub Actions release.yml run for ${TAG_NAME}"
  if [ "$INCLUDE_IOS" = true ]; then
    echo "  [6/8] Verify HEAD == ${TAG_NAME} commit; bash build-ipa.sh release --rebuild-kmp -o $IPA_PATH"
    echo "        gh release upload ${TAG_NAME} $IPA_PATH --clobber -R ${MAIN_REPO}"
  else
    echo "  [6/8] Skipped (--no-ios)"
  fi
  echo "  [7/8] gh release edit ${TAG_NAME} --title '${RELEASE_TITLE}' --notes-file ${NOTES_FILE}"
  if [ "$PUBLISH_XPOSED" = true ]; then
    echo "  [8/8] Download APK, stamp channel xposed, create release ${XPOSED_TAG} on ${XPOSED_REPO}"
  else
    echo "  [8/8] Skipped (no --xposed)"
  fi
  echo "Dry run complete: nothing was modified."
  exit 0
fi

echo "==> [1/8] Updating code lines badge..."
bash "$SKILL_DIR/scripts/update-code-badge.sh"

echo "==> [2/8] Updating app/build.gradle.kts and $PBXPROJ..."
sed -i.bak -E \
  -e "s/(versionCode[[:space:]]*=[[:space:]]*)[0-9]+/\1${VERSION_CODE}/" \
  -e "s/(versionName[[:space:]]*=[[:space:]]*)\"[^\"]+\"/\1\"${VERSION_NAME}\"/" \
  app/build.gradle.kts
rm -f app/build.gradle.kts.bak

sed -i.bak -E \
  -e "s/MARKETING_VERSION = [^;]+;/MARKETING_VERSION = ${VERSION_NAME};/" \
  -e "s/CURRENT_PROJECT_VERSION = [0-9]+;/CURRENT_PROJECT_VERSION = ${VERSION_CODE};/" \
  "$PBXPROJ"
rm -f "$PBXPROJ.bak"

if ! grep -q "versionCode = ${VERSION_CODE}" app/build.gradle.kts || ! grep -q "versionName = \"${VERSION_NAME}\"" app/build.gradle.kts; then
  echo "Error: Failed to verify version bump in app/build.gradle.kts!" >&2
  git diff app/build.gradle.kts
  exit 1
fi
if [ "$(grep -c "MARKETING_VERSION = ${VERSION_NAME};" "$PBXPROJ")" != "2" ] ||
   [ "$(grep -c "CURRENT_PROJECT_VERSION = ${VERSION_CODE};" "$PBXPROJ")" != "2" ]; then
  echo "Error: Failed to verify version bump in $PBXPROJ (expected 2 of each)!" >&2
  git diff "$PBXPROJ"
  exit 1
fi

echo "==> [3/8] Committing and pushing to main..."
git add app/build.gradle.kts "$PBXPROJ" README.md README_CN.md .agents/skills/release-new-version/ build-ipa.sh
if ! git diff --cached --quiet; then
  git commit -m "release: bump to ${VERSION_NAME}"
  git push origin main
fi

echo "==> [4/8] Tagging ${TAG_NAME} and pushing..."
if ! git rev-parse "${TAG_NAME}" >/dev/null 2>&1; then
  git tag "${TAG_NAME}"
  git push origin "${TAG_NAME}"
fi

echo "==> [5/8] Waiting for GitHub Actions release build CI for ${TAG_NAME}..."
RUN_ID=""
for i in {1..15}; do
  RUN_ID=$(gh run list -R "$MAIN_REPO" --workflow=release.yml --limit=10 --json databaseId,headBranch,status --jq ".[] | select(.headBranch == \"${TAG_NAME}\" and .status != \"completed\") | .databaseId" | head -n 1)
  if [ -n "$RUN_ID" ] && [ "$RUN_ID" != "null" ]; then
    break
  fi
  echo "Workflow run not ready yet, waiting 5s (attempt $i/15)..."
  sleep 5
done

if [ -z "$RUN_ID" ] || [ "$RUN_ID" = "null" ]; then
  echo "Error: Timed out waiting for CI workflow run for tag ${TAG_NAME} to appear!" >&2
  exit 1
fi

echo "Watching GitHub Actions run ID: ${RUN_ID}..."
gh run watch "$RUN_ID" -R "$MAIN_REPO" --exit-status

echo "==> [6/8] Building unsigned iOS IPA locally..."
if [ "$INCLUDE_IOS" = true ]; then
  # WHY: the IPA must be built from exactly the tagged commit; CI owns the Android APK, this Mac only adds the unsigned IPA for LiveContainer / self-signing users.
  TAG_COMMIT=$(git rev-list -n 1 "${TAG_NAME}")
  if [ "$(git rev-parse HEAD)" != "$TAG_COMMIT" ]; then
    echo "Error: HEAD ($(git rev-parse HEAD)) != tag ${TAG_NAME} commit ($TAG_COMMIT); refusing to build the IPA" >&2
    exit 1
  fi
  command -v xcodebuild >/dev/null 2>&1 || { echo "Error: xcodebuild not found, cannot build the iOS IPA on this Mac" >&2; exit 1; }
  bash build-ipa.sh release --rebuild-kmp -o "$IPA_PATH"
  gh release upload "${TAG_NAME}" "$IPA_PATH" --clobber -R "$MAIN_REPO"
  echo "IPA uploaded: $IPA_PATH"
else
  echo "Skipped (--no-ios)."
fi

echo "==> [7/8] Updating GitHub Release on ${MAIN_REPO}..."
gh release edit "${TAG_NAME}" -R "$MAIN_REPO" \
  --title "${RELEASE_TITLE}" \
  --notes-file "${NOTES_FILE}"

echo "Main release updated: https://github.com/${MAIN_REPO}/releases/tag/${TAG_NAME}"

if [ "$PUBLISH_XPOSED" = true ]; then
  echo "==> [8/8] Publishing to Xposed repository (${XPOSED_REPO})..."
  DOWNLOAD_DIR=$(mktemp -d -t zafiro-release-XXXXXX)

  gh release download "${TAG_NAME}" -R "$MAIN_REPO" -p "*.apk" --dir "$DOWNLOAD_DIR"
  APK_FILE=$(ls "$DOWNLOAD_DIR"/*.apk | head -n 1)

  if [ -z "$APK_FILE" ] || [ ! -f "$APK_FILE" ]; then
    echo "Error: Failed to download APK from main release!" >&2
    rm -rf "$DOWNLOAD_DIR"
    exit 1
  fi

  # WHY: GitHub release APK carries the github channel; re-stamp the same binary with xposed for Xposed repo.
  echo "Stamping xposed channel into $(basename "$APK_FILE")..."
  if ! python3 "$REPO_ROOT/tools/apk_channel.py" stamp "$APK_FILE" "$APK_FILE" xposed; then
    rm -rf "$DOWNLOAD_DIR"
    exit 1
  fi

  XPOSED_NOTES_FILE="${DOWNLOAD_DIR}/xposed_notes.md"
  sed -E \
    -e 's/欢迎 Star、提 Issue、参与贡献/项目已开源：https:\/\/github.com\/niki914\/zafiro/g' \
    -e 's/Welcome to Star, Issue, and contribute/Open source: https:\/\/github.com\/niki914\/zafiro/g' \
    "$NOTES_FILE" > "$XPOSED_NOTES_FILE"

  if ! grep -q "https://github.com/niki914/zafiro" "$XPOSED_NOTES_FILE"; then
    awk '
      /^---$/ {
        print "\nOpen source: https://github.com/niki914/zafiro\n\n---"
        next
      }
      { print }
      END {
        print "\n项目已开源：https://github.com/niki914/zafiro"
      }
    ' "$XPOSED_NOTES_FILE" > "${XPOSED_NOTES_FILE}.tmp" && mv "${XPOSED_NOTES_FILE}.tmp" "$XPOSED_NOTES_FILE"
  fi

  gh release create "${XPOSED_TAG}" "$APK_FILE" \
    -R "$XPOSED_REPO" \
    --title "${RELEASE_TITLE}" \
    --notes-file "$XPOSED_NOTES_FILE" \
    --latest

  rm -rf "$DOWNLOAD_DIR"
  echo "Xposed release published: https://github.com/${XPOSED_REPO}/releases/tag/${XPOSED_TAG}"
else
  echo "==> [8/8] Skipped Xposed repository release as requested."
fi

echo "================================================="
echo " Release ${VERSION_NAME} completed successfully! "
echo "================================================="
