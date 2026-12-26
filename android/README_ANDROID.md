# ANAYA — Native Android App (Kotlin + Jetpack Compose)

This folder contains the native Android Studio project for **ANAYA**, personalized for **Naman**.
No `GEMINI_API_KEY` is ever embedded in the APK — the app connects over HTTPS/WSS to the companion server (`server.ts`). The published web PWA remains completely intact and unchanged.

## Supported Android Features
1. **YouTube Search**: Say or type *"YouTube par Arijit Singh ke gaane search karo"* — opens YouTube app search (browser fallback if YouTube isn't installed).
2. **Open Installed Apps**: Say or type *"WhatsApp kholo"* / *"Instagram khol do"* / *"Settings kholo"* — uses Play-compliant `<queries>` launcher visibility (no `QUERY_ALL_PACKAGES`).
3. **Confirmation-Gated Phone Calls**: Say or type *"Mom ko call laga do"* or a phone number — Anaya **always asks for confirmation** via a modal dialog and Hindi voice prompt before placing a call (`ACTION_CALL` if `CALL_PHONE` is granted, or `ACTION_DIAL` fallback).
4. **Torch & Volume Controls**: Say or type *"Torch on kar do"*, *"Torch off"*, *"Volume 70 percent kar do"*, *"Volume badhao"*, or *"Mute"*.
5. **Hindi Female Voice**: Locked `hi-IN` female Android `TextToSpeech` + `Kore` (`hi-IN`) Gemini Live audio.
6. **Two-Way Gemini Live Voice**: `AudioRecord` (16 kHz PCM16), `AudioTrack` (24 kHz PCM16), `AudioFocusRequest`, foreground microphone service with visible **Stop listening** notification action, and full Logcat + in-app Diagnostics.

## Permissions Used
- `RECORD_AUDIO` — requested **only** when connecting a Live voice session, with rationale dialog.
- `FOREGROUND_SERVICE_MICROPHONE` / `POST_NOTIFICATIONS` — visible notification while listening.
- `CALL_PHONE` / `READ_CONTACTS` — optional, requested **only** when Naman uses a calling command.
- `CAMERA` flash — uses `CameraManager.setTorchMode` with `android.hardware.camera.flash` marked `required="false"`.

## Build & Install APK (Zero Manual Coding)

### Option A — Cloud Build via GitHub Actions (No Android Studio Needed)
1. Push this repository to GitHub.
2. Open the **Actions** tab → **Build ANAYA Android APK** (runs automatically on pushes touching `android/` or manually via **Run workflow**).
3. Download the **`ANAYA-debug-apk`** artifact and install `app-debug.apk` on your Android phone.

### Option B — Android Studio
1. Open **Android Studio** (Ladybug / 2024.2+).
2. Choose **Open** and select the `android/` folder.
3. Let Gradle sync (`compileSdk 35`, `minSdk 26`, Gradle `8.11.1`).
4. *(Optional)* Copy `android/local.properties.example` to `android/local.properties` to override backend URLs (never put `GEMINI_API_KEY` in the APK).
5. Select **Build → Build Bundle(s) / APK(s) → Build APK(s)** (or click **Run** with USB Debugging enabled).
6. Download **Hindi (India)** voice data under **Android Settings → Text-to-speech output** for best offline fallback quality.
