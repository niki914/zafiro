---
name: release-new-version
description: Use when the user wants to release a new Zafiro version — drafting bilingual release notes, deciding the next version number, and running the automated release script to publish to GitHub (and optionally the Xposed repo).
---

# Release New Version

Release workflow for Zafiro.

Repos involved:

| Repo | Tag format | Release notes |
|------|-----------|---------------|
| `niki914/zafiro` (main, open source) | `v<code>-<name>` e.g. `v24-2.27.0101` | Full bilingual notes |
| `Xposed-Modules-Repo/com.niki914.zafiro` (closed) | `<code>-<name>` e.g. `24-2.27.0101` | Same feature entries, closing line points back to the main repo. **Optional — ask the user every time.** |

CI builds and signs one APK when a tag is pushed to the main repo, stamps channel `github` into its APK Signing Block, and uploads that file as the GitHub Release asset. The Xposed repo has no CI; its release is automated by the release script via `tools/apk_channel.py stamp`. Never build the Android APK locally.

iOS is the sole local-build exception: after CI succeeds, the release script builds one **unsigned** IPA on the release Mac via `./build-ipa.sh release --rebuild-kmp` and uploads it to the same GitHub Release as `zafiro-release.ipa`. Unsigned is deliberate — the iOS audience runs the app in LiveContainer or re-signs it (e.g. TrollStore); there is no App Store path, and a personal-team signature (7-day expiry, device-bound) would be useless on a public download. Skip only with `--no-ios`.

> [!IMPORTANT]
> **Zero Manual File Editing During Release**: The release script (`release-exec.sh`) automatically updates `versionCode` and `versionName` in `app/build.gradle.kts`, `MARKETING_VERSION` and `CURRENT_PROJECT_VERSION` in `appleApp/Zafiro.xcodeproj/project.pbxproj` (both configurations), counts lines and updates badges in `README.md` and `README_CN.md`, commits, tags, and pushes. Do **NOT** manually edit `app/build.gradle.kts`, `project.pbxproj`, or `README.md` for a release.

## Phase 1 — Gather facts

Collect all of this before asking the user anything:

1. **Local version**: read `versionCode` / `versionName` from `app/build.gradle.kts`, and `CURRENT_PROJECT_VERSION` / `MARKETING_VERSION` from `appleApp/Zafiro.xcodeproj/project.pbxproj` (both configurations).
2. **Recent release baseline & style reference**: View the latest 4 releases via `gh release list -R niki914/zafiro --limit 4`. Inspect the latest release tag (`v<code>-<name>`) as the baseline, and read the release notes of the latest 4 releases (`gh release view <tag> -R niki914/zafiro`) to strictly align with their tone and sentence structures. **Only inspect the latest 4 releases**.
3. **Changes since last release**: commits and merged PRs from the last release tag to `origin/main`:
   ```bash
   git log v<code>-<name>..origin/main --oneline --no-merges
   gh pr list -R niki914/zafiro --state merged --limit 50 --json number,title --jq '.[] | "\(.number) \(.title)"'
   ```
4. If local versions do not match the latest release tag, or Android and iOS values disagree with each other: **stop** and ask the user how to proceed. Do not guess.

Summarize the changes for the user in plain language before drafting.

## Phase 2 — Draft release notes (iterate until explicit approval)

Write bilingual notes (**English first, `---`, then Chinese**) from the change list. Apply these rules strictly — they are derived **only from the latest 4 releases**:

1. **Derive tone and style only from the latest 4 releases.** Do not reference older releases.
2. **Only user-perceivable changes.** New features, visible improvements, refactors with user-facing impact. Never list chores, CI fixes, string cleanups, dependency bumps, internal renames.
3. **Bug fixes are always vague.** Collapse all fixes into one line: "Fixed several issues and improved overall interaction experience" / "修复了一些问题，优化整体交互体验". Optionally append one phrase naming the improved area (e.g. "优化了虚拟屏幕执行效率"). Never enumerate specific bugs.
4. **4–8 numbered entries.** Feature names are brand terms (Phone Use, Skills System, Virtual Display) — keep them consistent with past usage.
5. **Breaking changes get a blockquote before the list**, in both languages, telling users what to do.
6. **Milestone items** (e.g. "仓库已开源，欢迎 Star、提 Issue、参与贡献") go as the final entry when applicable.
7. **Format rules**:
   - English list first, followed by a blank line, `---`, blank line, then Chinese list.
   - No language headers (no `**English**` or `**中文**` labels).
   - Lists start directly with `1. ...`.

Present the draft. The user will revise it — redraft and repeat until the user explicitly approves. Approval is an explicit statement from the user, not silence.

Few-shot (real entries from recent releases):

- Good feature entry: see the releases
- Good vague fix entry: `6. Fixed several issues and improved overall interaction experience` / `修复了一些问题，优化整体交互体验`
- Bad entry (do not write): `fix: hold a still frame across the virtual display morph` — too specific; fold into "Fixed several issues"
- Bad entry (do not write): `chore: update dependencies` — not user-perceivable, drop entirely

## Phase 3 — Propose version number (iterate until explicit approval)

Date-based naming, no semver pumping:

- `versionName` (Android) / `MARKETING_VERSION` (iOS) = `2.<YY>.<MMDD>` of the release date, zero-padded — e.g. `2.27.0101` for 2027-01-01. `2.` is a fixed generation marker; the zero-padded `MMDD` keeps string order equal to chronological order. The leading zero is fine: the iOS audience is LiveContainer / self-signing (e.g. TrollStore), not the App Store.
- `versionCode` (Android) / `CURRENT_PROJECT_VERSION` (iOS, both configurations) = strictly sequential integer (`currentCode + 1`), identical on both platforms. The code is the machine-facing monotonic counter platforms compare on upgrade; it is not shown to users.
- Same-day second release: the name repeats the same date and only the code distinguishes it (tag differs by code). Revisit naming only if that actually happens.

The script enforces this: it rejects a name not matching `2.<YY>.<MMDD>` and a code other than `currentCode + 1`.

Propose the new `versionCode` and `versionName` with a one-line justification referencing the change list. Iterate with the user until explicit approval of the version numbers.

## Phase 4 — Execute

Confirm once more before anything irreversible (exact version number, tag, target commit, whether to publish to Xposed, and whether to include the iOS IPA).

1. Ask whether to publish to Xposed repo:
   - "这次要发 Xposed 仓库吗？"
2. Save the approved bilingual release notes into a temporary file (e.g. `/tmp/zafiro-release-notes.md`).
3. Optionally dry-run first — validates the name format and `currentCode + 1`, exercises the version seds on temp copies, and prints the full plan. It modifies nothing and calls no `gh`/`git` writes, `xcodebuild`, or Gradle:

```bash
bash .agents/skills/release-new-version/scripts/release-exec.sh <new code> <new name> /tmp/zafiro-release-notes.md --dry-run
```

4. Run the automated release execution script from repo root:

```bash
# Main repo (Android + iOS IPA):
bash .agents/skills/release-new-version/scripts/release-exec.sh <new code> <new name> /tmp/zafiro-release-notes.md

# Main repo + Xposed repo:
bash .agents/skills/release-new-version/scripts/release-exec.sh <new code> <new name> /tmp/zafiro-release-notes.md --xposed

# Skip the iOS IPA (e.g. not on the release Mac):
bash .agents/skills/release-new-version/scripts/release-exec.sh <new code> <new name> /tmp/zafiro-release-notes.md --no-ios
```

The script automates:
1. Re-counting code lines and updating the badge in `README.md` and `README_CN.md` (`update-code-badge.sh`).
2. Updating `versionCode` and `versionName` in `app/build.gradle.kts`, and `MARKETING_VERSION` / `CURRENT_PROJECT_VERSION` in both configurations of `appleApp/Zafiro.xcodeproj/project.pbxproj` (verified: exactly 2 occurrences each).
3. Committing `release: bump to <new name>` and pushing to `origin main`.
4. Creating tag `v<code>-<name>` and pushing to `origin`.
5. Waiting for GitHub Actions release build CI to succeed (`gh run watch`).
6. Unless `--no-ios`: verifying local `HEAD` is the tag commit, building the unsigned IPA locally (`./build-ipa.sh release --rebuild-kmp -o appleApp/build/zafiro-release.ipa`), and uploading it to the GitHub Release (`gh release upload --clobber`).
7. Updating the GitHub Release title to `Release - <name>` and replacing CI notes with approved bilingual notes.
8. If `--xposed` is given: downloading the GitHub Release APK, stamping channel `xposed` (`tools/apk_channel.py stamp`), and creating the release on `Xposed-Modules-Repo/com.niki914.zafiro`.

## Known pitfalls

- **Unsigned IPA will not install on stock iOS.** Expected, not a bug: users import it into LiveContainer or re-sign it themselves (TrollStore / SideStore). Never upload a personal-team-signed IPA instead — it expires in 7 days and is bound to your devices, so it is useless to anyone else.
- **IPA step fails after CI succeeded.** The GitHub Release and APK are already intact, but the script has exited before updating release notes. Do **not** re-run `release-exec.sh` (the version is already bumped). Recover manually: `bash build-ipa.sh release --rebuild-kmp -o appleApp/build/zafiro-release.ipa && gh release upload <tag> appleApp/build/zafiro-release.ipa --clobber -R niki914/zafiro`, then update the release title/notes with `gh release edit`.
- **Release IPA containing the debug KMP.** `shared-apple/Package.swift` links the debug XCFramework path for every configuration. `./build-ipa.sh` rebuilds the selected variant, syncs it onto that path, and stamps the variant; a mismatched stamp forces a rebuild. Do not bypass `build-ipa.sh` (e.g. raw `xcodebuild`) for a release IPA.
- **CI build failure: Aliyun Maven mirror 502.** Overseas GitHub Actions runners intermittently fail on the Aliyun mirror if it is ordered before `mavenCentral()` / `gradlePluginPortal()` in `settings.gradle.kts`. Standard sources go first, Aliyun after. If CI fails on dependency resolution, check the mirror order.
- **Channel stamp rejected.** `tools/apk_channel.py stamp` exits non-zero when `apksigner` is missing, the APK has no v2/v3 signing block, `apksigner verify` fails, the signer certificate changes, or the channel does not read back. `apksigner` is `build-tools/<version>/apksigner` under `ANDROID_HOME`, or the `APKSIGNER` path.
- **Tag already exists / CI failed and needs a re-trigger.** The same tag cannot be pushed twice:
  ```bash
  git push origin :v<code>-<name>   # delete remote tag
  git tag -d v<code>-<name>         # delete local tag
  git tag v<code>-<name>            # re-tag at latest commit
  git push origin v<code>-<name>
  ```

## Hard rules

- Never build the Android APK locally. CI builds it. The sole local-build exception is the unsigned iOS IPA in step 6 of `release-exec.sh`, only after the CI Release exists and local `HEAD` equals the tag commit.
- Upload only the unsigned IPA produced by `build-ipa.sh` (`CODE_SIGNING_ALLOWED=NO`). Never commit signing material (`Signing.local.xcconfig`, certificates, provisioning profiles) and never upload a signed IPA.
- Never edit `app/build.gradle.kts`, `project.pbxproj`, or `README.md` manually for release — `release-exec.sh` handles all version and badge updates.
- Stamp a distribution channel only with `tools/apk_channel.py stamp`. CI stamps `github` on the GitHub Release asset. The Xposed publish path stamps `xposed`.
- Never modify `versionName` / `MARKETING_VERSION` without explicit user approval, and never depart from the `2.<YY>.<MMDD>` format without explicit user approval.
- Never push a tag without showing the user the exact tag and target commit first.
- If any state is ambiguous (local ≠ remote, tag exists, CI red), stop and ask.
