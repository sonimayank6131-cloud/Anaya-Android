# ANAYA — Android Project Package (Ready to Build APK)

This archive contains the complete native Android Studio project for **ANAYA** plus the automated GitHub Actions workflow that compiles the debug APK.
No API keys or secrets are included.

## Option 1: Automatic Cloud APK Build (No Android Studio Needed)
1. Unzip this archive and push its contents to a GitHub repository (keeping the `android/` folder and `.github/workflows/build-android-apk.yml` at the repository root).
2. Open the **Actions** tab on GitHub and run **Build ANAYA Android APK** (or wait for the automatic run on push).
3. Download the **`ANAYA-debug-apk`** artifact and install `app-debug.apk` on your Android phone.

## Option 2: Build in Android Studio
1. Unzip this archive and open the `android/` folder in **Android Studio** (Ladybug / 2024.2+).
2. Let Gradle sync (`compileSdk 35`, `minSdk 26`, Gradle `8.11.1`).
3. Optional: copy `android/local.properties.example` to `android/local.properties` to override backend URLs. Never place `GEMINI_API_KEY` inside the APK.
4. Click **Build → Build Bundle(s) / APK(s) → Build APK(s)** or **Run** on your Android device.
