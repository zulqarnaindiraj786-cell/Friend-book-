# Simple Counter (Android / Kotlin)

A tiny single-screen counter targeting Android API 36. It works offline, stores no counter history, and requests no Android permissions. Button taps use Android's built-in haptic feedback API (no vibration permission required); users can toggle haptics in Settings. The app includes a link to the [Privacy Policy](https://telegra.ph/Privacy-Policy-for-Number-Counter-12-17).

## Build a debug APK

From the repository root, with JDK 17 and Android SDK 36 installed:

```sh
./gradlew -p simple-counter :app:assembleDebug
```

APK output: `simple-counter/app/build/outputs/apk/debug/app-debug.apk`.

For Google Play, create and use a separate application ID and signing key. Store signing credentials in GitHub Actions Secrets, never in source control. Passing an Android build does not guarantee Play approval; follow Play Console's current target API, Data safety, content, testing and account requirements.
