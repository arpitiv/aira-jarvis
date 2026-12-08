# AIRA OS v2.0.0 FINAL — Build & Release Notes

## 1. Exact One-Push Build Steps
1. Deploy `aira_v27.0_final_web.zip` to Cloudflare Pages (`aira-ai-9cd.pages.dev`).
2. Download `aira_v2.0.0_FINAL_android.zip` to your phone's Download folder and run in Termux:
   ```bash
   Z=$(ls -t ~/storage/downloads/*v2.0.0_FINAL*.zip ~/storage/shared/Download/*v2.0.0_FINAL*.zip 2>/dev/null | head -n 1); cd ~/aira-jarvis && unzip -o "$Z" -d . && git add -A && git commit -m "AIRA v2.0.0 FINAL" && git push
   ```
3. Download **`AIRA-v2.0.0-FINAL-APK`** from GitHub Actions Artifacts and install.

## 2. Optional Permanent Release Keystore (Recommended Once!)
To ensure future APK updates install smoothly without uninstalling and to avoid Play Protect debug-key delays, add these 4 GitHub Repository Secrets (`Settings -> Secrets and variables -> Actions`):
- `AIRA_KEYSTORE_B64`: Base64-encoded `.jks` keystore (`base64 -w0 aira-release.jks`)
- `AIRA_KEYSTORE_PASS`: Keystore password
- `AIRA_KEY_ALIAS`: Key alias (e.g. `aira`)
- `AIRA_KEY_PASS`: Key password
*(If not set yet, the workflow automatically falls back to debug signing so your build never fails.)*

## 3. What Was Verified vs. Not Locally Verified
- **Verified:** All 17 XML files (`xml.etree.ElementTree`), all 17 Kotlin source files (brace balance, regex escape lint, Manifest references), all JS blocks & `sw.js` (`node --check`), 246 unique HTML IDs (`0` duplicates), ZIP integrity (`testzip() is None`).
- **Not Locally Verified (Offline Sandbox):** Full Gradle/Android SDK compilation (`gradle assembleRelease`) runs on GitHub Actions `ubuntu-latest` (no Android SDK installed inside offline VM).

## 4. Play Protect & Accessibility Pilot Note
India Android 14/15 Google Play Protect hard-blocks sideloaded APKs that declare `BIND_ACCESSIBILITY_SERVICE`. Therefore, `AccessibilityService` is intentionally omitted from the sideloaded `AndroidManifest.xml` so users can install cleanly. Re-enable only for store-verified (Indus Appstore) or appealed builds.
