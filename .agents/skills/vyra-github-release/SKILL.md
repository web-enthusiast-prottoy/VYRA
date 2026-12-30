---
name: vyra-github-release
description: Build, consistently sign, tag, and publish VYRA Android APK releases to GitHub (web-enthusiast-prottoy/VYRA) so installed phones receive seamless in-place OTA updates via GitHubUpdater without signature mismatch errors.
---

# VYRA GitHub Release & Consistent Signing Skill

Use this workflow whenever publishing a new VYRA build so devices already running `v0.18+` automatically detect, download, and install the update without signature conflicts (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`).

## Signing Key Rules (Critical)
1. **Expected Public Signing Certificate SHA-256:**
   `5d11bb36e4baeea78f55c5dd49b433173bc4133f98fe89b87a945c00c00f2a03`
   (`CN=Android Debug, O=Android, C=US`)
2. **Local Persistent Keystore (never commit to git):**
   `~/.android/vyra-signing.keystore` (copied from the original `~/.android/debug.keystore` that signed `v0.14`–`v0.19`).
   `app/build.gradle` automatically signs both `debug` and `release` variants with `~/.android/vyra-signing.keystore` whenever present on the build machine.
3. **GitHub Actions CI Secret (optional for CI-built tags):**
   If building inside `.github/workflows/release.yml` instead of uploading from macOS, the repo secret `DEBUG_KEYSTORE_B64` **must** contain the base64 of `~/.android/vyra-signing.keystore`:
   ```bash
   # Upload once to GitHub Actions secrets (never commit the output to git):
   base64 -i ~/.android/vyra-signing.keystore | gh secret set DEBUG_KEYSTORE_B64 --repo web-enthusiast-prottoy/VYRA
   ```
   **Never** let an ephemeral CI runner generate a random debug keystore on a published release, or existing phones will reject the OTA update.

## Release Checklist
1. **Bump Version in `app/build.gradle`:**
   Increment `versionCode` (`+1`) and `versionName` (`'0.X'`). Must be strictly greater than the latest tag on GitHub for `GitHubUpdater.isNewerVersion` to trigger.
2. **Verify Build, Unit Tests & Lint:**
   ```bash
   export JAVA_HOME="$HOME/Desktop/Anti Projects/Batash VR/tooling/jdk/Contents/Home"
   export ANDROID_HOME="$HOME/Library/Android/sdk"
   ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --console=plain
   ```
   Require `0` unit test failures, `0` skipped tests, and `0` lint errors.
3. **Verify Signing Certificate Matches Before Uploading (Mandatory Gate):**
   ```bash
   "$ANDROID_HOME/build-tools/34.0.0/apksigner" verify --print-certs app/build/outputs/apk/debug/app-debug.apk
   ```
   Confirm `Signer #1 certificate SHA-256 digest` equals:
   `5d11bb36e4baeea78f55c5dd49b433173bc4133f98fe89b87a945c00c00f2a03`
   Stop if it does not match.
4. **Commit, Tag & Push Source:**
   ```bash
   VERSION="0.X" # match versionName
   git add -A
   git commit -m "VYRA v${VERSION}"
   git tag -f "v${VERSION}"
   git push origin main "v${VERSION}"
   ```
5. **Attach the Signed APK to GitHub Releases:**
   `GitHubUpdater` only sees updates once an `.apk` asset is attached to a non-draft GitHub Release (`vyra-vX.Y.apk` or `app-debug.apk`):
   ```bash
   gh release create "v${VERSION}" \
     "app/build/outputs/apk/debug/app-debug.apk#vyra-v${VERSION}.apk" \
     --repo web-enthusiast-prottoy/VYRA \
     --title "VYRA v${VERSION}" \
     --generate-notes
   ```
   (If a release already exists without the `.apk` asset, use `gh release upload "v${VERSION}" "app/build/outputs/apk/debug/app-debug.apk#vyra-v${VERSION}.apk" --clobber`.)
6. **Verify Live OTA Endpoint:**
   ```bash
   curl -s "https://api.github.com/repos/web-enthusiast-prottoy/VYRA/releases/latest" | grep -E "tag_name|browser_download_url"
   ```
   Confirm `tag_name` (`v0.X`) and a valid `.apk` `browser_download_url` are returned.
