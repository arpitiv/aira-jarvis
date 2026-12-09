# AIRA OS v2.4.0 — MASTER BUILD NOTES (P0–P7 + Addendum A–E)

## Core Guarantees
1. **Voice & Audio HAL 100% Untouched**: `AiraCoreService` preserves the verified `AudioSource.MIC` + `USAGE_MEDIA` + `8KB` buffer + `180ms` VAD + Gemini Live Aoede voice pipeline untouched.
2. **Zero Personal Hardcoding (Addendum A)**: All hardcoded names, exam goals, cities, and subjects have been removed. Everything is user-defined via onboarding/profile/memory. **Student Pack** (`pack_student`) is OFF by default and enabled in Settings with 100% user-defined subjects & goals.
3. **Battery & Phone Health Guardian (Addendum D)**: Zero polling loops; wake-word defaults to `off` (presets: `off` | `screen_on_only` | `always_low_power`); `AiraBootReceiver` restores on boot ONLY if user enables `wake_boot_restore`. `PhoneHealthGuardian` monitors AIRA's own CPU/heap/thermal/battery/RAM on demand and auto-throttles (pauses wake-word + sets Low render quality) with a plain Hinglish notification if phone temp ≥ 41°C, thermal ≥ MODERATE, battery ≤ 15%, or Battery Saver is ON.
4. **Two Flavors (`store` vs `direct`)**:
   - `store`: `AiraPilotService` (`tap_text` + coord fallback, `swipe`, `scroll`, `type`, `back/home/recents`, `read_screen`, `lock_screen`, `screenshot`, `undo`, `whatsapp_send` with `CONFIRMED:` Ask-first guard, banking/UPI/password blocklist, spoken `FLAG_SECURE` explanation), `AccessibilityDisclosureActivity`, `QUERY_ALL_PACKAGES`, 3× Vol-Down Rescue.
   - `direct`: Zero `AccessibilityService` or `QUERY_ALL_PACKAGES` declarations.

## Install Order & ADB / Shizuku Command (`store` flavor on Android 14–16)
```bash
adb install -r -g app-store-release.apk
adb shell appops set com.arpit.airajarvis ACCESS_RESTRICTED_SETTINGS allow
```
(Or use **Shizuku + Install with Options** with **`Allow Restricted Permissions`** checked.)

## Honest Device Report (OPPO K13x 5G · `CPH2753` · Android 16 / ColorOS 16)
- **REAL (Works Reliably)**:
  - Aoede Live voice, `<50ms` local commands, cached Aoede clips, exact reminders (`AlarmManager`), 4×2 HUD widget, Mini-Iris lock-screen overlay (`setShowWhenLocked`/`setTurnScreenOn`), Phone Health Guardian own-process CPU/RAM/thermal/battery temp, Decision Engine + Trust Ladder, Calibrated Oracle, Student Pack, and `store` Phone Pilot (`tap_text`, `swipe`, `scroll`, `undo`, `lock_screen`, `screenshot`).
- **PARTIAL (Depends on User Grants / ColorOS Settings)**:
  - **Background `TelecomManager.placeCall` (Task Delegation)**: Requires `CALL_PHONE` runtime permission + "Allow background activity" + Auto-launch enabled in ColorOS App Management. If ColorOS blocks background call placement, AIRA retries once after 5 minutes and falls back to SMS (`SEND_SMS`).
  - **Lock-Screen Porcupine Wake Word**: Requires "Allow background activity" + ColorOS Auto-launch + Battery optimization exemption (OEM guide in Settings).
- **CANNOT WORK ON ANDROID (OS-Enforced Limits)**:
  - **Call-Stream Audio Injection**: Android blocks third-party apps from injecting audio directly into the cellular voice uplink; delegated call playback uses **speakerphone playback** instead and never records the call.
  - **Other Apps' CPU / Exact Per-App Battery %**: Android restricts third-party apps from reading other apps' CPU or per-app battery drain (AIRA reports its own numbers honestly and offers a button to open Android Battery Settings).
  - **Reliable On-Device Voice-Match Biometrics**: Not available without heavy speaker-verification ML; AIRA reports `voiceMatchAvailable: false` and enforces unlock/confirmation on locked-screen sensitive actions.
  - **`FLAG_SECURE` Screens**: Banking/UPI/password apps block screen reading at the OS level and are hard-blocked by AIRA.

## Master Test Checklist (P0–P7 + Addendum A–E)
- [ ] **Voice Untouched**: Tap mic → verify Aoede voice tone, speed, and barge-in match `v2.3.0`.
- [ ] **Delegated Call (2 min ahead, phone locked)**: Stage a call 2 minutes ahead → confirm → lock phone → verify 30s warning notification with **CANCEL CALL** button appears.
- [ ] **30s Cancel Test**: Tap **CANCEL CALL** on the 30s notification → verify call does NOT place and cancellation notice appears.
- [ ] **No-Answer / Blocked Fallback**: Test delegated call without `CALL_PHONE` or unanswered → verify 5-minute retry + SMS fallback notice.
- [ ] **Locked-Screen Wake & Policy**: Trigger Assistant/wake while locked → verify Mini-Iris overlay appears, `"time kya hai"` works, and `"call ..."` asks to unlock.
- [ ] **Phone Health Guardian & Thermal Throttle**: Ask `"Aira, kya tum meri phone slow kar rahi ho?"` → verify honest RAM/CPU/temp numbers + Android Battery Settings note; turn on Battery Saver → verify auto-throttle notification and wake-word pause.
- [ ] **1-Hour Idle Battery Test**: Leave phone idle 1 hour with wake preset `off` (and separately `screen_on_only`) → verify Android Battery Settings shows near-zero background drain (`< 1 mAh` when `off`).
- [ ] **Zero Hardcoding & Student Pack**: Fresh install → verify no personal names/goals prefilled, `pack_student` is OFF by default, and enabling it lets you add custom subjects/chapters.


## Custom Active / Shutdown Schedule (Class Mode vs Room Mode)
- `ActiveScheduleManager.kt`: User sets custom Shutdown Hours (e.g., class hours `08:00–14:00`) with zero background polling.
- During **Shutdown Hours** (or 1-tap Widget **⏻ SHUTDOWN** / voice `"complete shutdown"`): mic, wake-word, lock-screen overlay, and proactive nudges stay completely OFF (zero battery, zero chance of speaking in class).
- During **Active Hours** (when phone is with you): lock-screen full Aoede response works over the lock screen (`setShowWhenLocked` + `setTurnScreenOn`), while banking/UPI/passwords/data-wipe remain hard-blocked for safety.
- [ ] **Schedule Test**: Enable Shutdown Window for current hour → verify lock-screen Assistant/wake stays silent; turn off Shutdown Window → verify full lock-screen Aoede response resumes immediately.
