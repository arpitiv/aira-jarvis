# AIRA OS — Indus Appstore & Google Play Accessibility Checklist

## 1. Two Build Flavors (Same Codebase)
- **`store` (`app-store-release.apk`)**: Full AIRA OS including `AiraPilotService` (`AccessibilityService`), `AccessibilityDisclosureActivity`, Full Phone Pilot, and background 3x Volume-Down Emergency Rescue. Submit this APK to **Indus Appstore** and later **Google Play**.
- **`direct` (`app-direct-release.apk`)**: Zero AccessibilityService code or manifest declaration. Share this APK via WhatsApp, Telegram, or direct website download links so India Play Protect never blocks sideloading.

---

## 2. Testing `store` on Your Phone via ADB (No Play Protect Block)
Play Protect's India sideload block triggers on browser/file-manager installs, NOT on ADB or store installs.

### Option A: PC / Laptop USB ADB
1. On OPPO K13x: **Settings -> About device -> Version -> Tap Build number 7 times** to enable Developer Options.
2. **Settings -> Additional settings -> Developer options -> Enable USB debugging** (and **Disable permission monitoring** if shown on ColorOS).
3. Connect USB cable and run:
```bash
adb install -r app-store-release.apk
```
*(If upgrading from a differently signed APK, run `adb uninstall com.arpit.airajarvis` first, then `adb install app-store-release.apk`.)*

### Option B: Phone-Only Wireless ADB in Termux (No PC Needed)
1. Enable **Wireless debugging** in Developer Options -> tap **Pair device with pairing code**.
2. In Termux:
```bash
pkg install android-tools -y
adb pair <IP>:<PAIR_PORT> <PAIR_CODE>
adb connect <IP>:<CONNECT_PORT>
adb install -r ~/storage/downloads/app-store-release.apk
```

---

## 3. Google Play & Indus Permission Declaration Answers

### Core Functionality Justification (What to Claim)
Justify `AccessibilityService` ONLY for these two core user-initiated features:
1. **Hands-Free Voice Phone Pilot:** Enables users to navigate apps, scroll, tap labeled buttons, type voice-dictated text, and read active screen text aloud strictly upon explicit voice command.
2. **Background Emergency Rescue Trigger (3x Volume-Down):** Detects triple Volume-Down key press even when the screen is off to trigger a 5-second cancellable Emergency Rescue flow (Fake Call + Trusted Contact SMS).

### Why Narrower APIs Do Not Suffice
- Android does not provide a non-Accessibility API to perform cross-app UI gestures (tap/scroll/type), read active foreground UI text on demand, or intercept hardware Volume-Down key combos when the screen is off.
- Standard features (opening apps, alarms, flashlight, DND, YouTube/Google search) already use standard Android Intents and APIs (`DeviceController.kt`) — Accessibility is NOT used for them.

### Data Collection & Privacy Declaration
- **Zero-server storage:** AIRA operates no backend database for screen content or user logs.
- **On-device & BYOK:** Screen node text is read transiently in RAM only during an active user command. Only the user's explicit command context is sent to Google Gemini using the user's own API key.
- **Hard-blocked sensitive apps:** Banking, UPI (`phonepe`, `gpay`, `paytm`, `bhim`, `sbi`, `hdfc`, `icici`, `axis`, `kotak`), wallets, password managers, authenticators, and `FLAG_SECURE` screens are hard-blocked in `AiraPilotService.kt`.
- **No covert behavior:** Prominent full-screen disclosure (`AccessibilityDisclosureActivity.kt`) requires an affirmative tap before opening Android Accessibility Settings.

---

## 4. Privacy Policy Mandatory Points
Ensure your hosted Privacy Policy explicitly states:
1. AIRA uses Android's `AccessibilityService` API solely for user-initiated hands-free voice automation and 3x Volume-Down emergency rescue.
2. AIRA does **not** record audio passively, does **not** log keystrokes, does **not** read notifications/messages in the background, and does **not** store or transmit screen data to any AIRA server.
3. All AI requests go directly from the user's device to Google Gemini using the user's own API key.
4. Financial, UPI, banking, and password-manager apps are strictly excluded and blocked.
5. Users can revoke Accessibility permission at any time in Android Settings or via Ghost Mode.

---

## 5. Required Review Video & Screenshots (30–45 Seconds)
Record ONE continuous, unedited screen recording on your phone showing:
1. **0:00–0:10:** Opening AIRA -> tapping **Enable Phone Pilot** -> full-screen **Prominent Disclosure** (`AccessibilityDisclosureActivity`) clearly visible on screen.
2. **0:10–0:20:** Tapping **`I UNDERSTAND & CONTINUE TO ACCESSIBILITY`** -> Android Accessibility Settings opening -> toggling **AIRA Phone Pilot (Store)** ON.
3. **0:20–0:32:** Returning to AIRA -> running a harmless voice/pilot action (e.g., scroll down / read screen / self-test PASS).
4. **0:32–0:42:** Opening a UPI/banking app -> showing AIRA blocking the action with the safety message.

Upload this video as an unlisted YouTube link for Google Play Console's Accessibility Declaration form, and attach screenshots of the Prominent Disclosure screen if Indus Appstore support asks.

## 6. Indus Appstore Pre-Upload Check
Email/message Indus Developer Support before submitting `app-store-release.apk`:
> "Hi Indus Team, our voice assistant app AIRA OS (`com.arpit.airajarvis`) includes an optional, opt-in `AccessibilityService` for hands-free voice navigation and emergency 3x Volume-Down rescue, with a full-screen prominent disclosure before settings and a hard blocklist for all banking/UPI/password apps. Please confirm if this is approved for listing on Indus Appstore."
