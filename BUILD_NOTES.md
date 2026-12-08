# AIRA OS v2.1.0 — Stabilization Pass Build Notes (Safe + Power Flavors)

## 1. Two Flavors Built in ONE GitHub Actions Run
- **`AIRA-v2.1.0-SAFE-APK`**: Zero `AccessibilityService` anywhere — 100% Play-Protect-safe for direct sharing & website downloads. Emergency 3× Vol-Down works in foreground + Quick-Settings `AIRA SOS` tile + Settings Test button.
- **`AIRA-v2.1.0-POWER-APK`**: Adds `AiraPilotService` (`AccessibilityService`) for background/screen-off 3× Vol-Down + full Phone Pilot (tap, swipe, scroll, type, back/home/recents, readScreen, Banking/UPI blocklist). Install via ADB (`adb install -r app-power-release.apk`) or submit to Indus Appstore.

## 2. How to Create Free "Aira" Wake-Word (.ppn) on Picovoice Console
1. Sign up free at `https://console.picovoice.ai/` (Free Personal Tier).
2. Copy your **AccessKey** from the dashboard and paste it into AIRA → `⛨ PRIVACY → PORCUPINE WAKE-WORD`. *(Built-in `"JARVIS"` works immediately with just this AccessKey!)*
3. For custom `"Aira"` wake-word: in Picovoice Console click **Porcupine → Train Custom Wake Word**, type `Aira`, choose platform **Android**, click **Train**, and download `Aira_en_android.ppn`.

## 3. Zero Robotic Voice Guarantee
All `android.speech.tts.TextToSpeech` code has been completely removed from `AiraCoreService.kt` and `MainActivity.kt`. AIRA speaks ONLY via Gemini Live `Aoede` streaming PCM or cached `Aoede` clips (`AoedeClipCache.kt`), falling back to silent haptic + HUD text if offline/uncached.
