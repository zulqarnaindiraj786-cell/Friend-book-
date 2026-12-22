# Number Counter (Android / Kotlin)

A simple offline counter targeting Android API 36. It includes a persistent light/dark theme setting. It supports up to 20 separately saved counters, selectable tap increments, optional per-counter targets with progress, light/dark themes, reset confirmation, and one-step undo. Counter values and preferences are kept on-device only; the app requests no Android permissions. Button taps can provide optional haptic and sound feedback (no vibration or audio permissions required). Choose a soft or classic click in Settings; reaching a saved goal plays a short chime. Sound, haptics, and theme preferences stay on-device. The app includes a link to the [Privacy Policy](https://telegra.ph/Privacy-Policy-for-Number-Counter-12-17).

## Build a debug APK

From the repository root, with JDK 17 and Android SDK 36 installed:

```sh
./gradlew -p simple-counter :app:assembleDebug
```

APK output: `simple-counter/app/build/outputs/apk/debug/app-debug.apk`.

For Play Console readiness notes and the remaining publisher-side steps, see [PLAY_CONSOLE.md](PLAY_CONSOLE.md). The current application ID is `com.ztstudio.numbercounter`; confirm it is the desired permanent ID before the first Play upload. The debug APK is for device testing only. A Play release needs a signed Android App Bundle (AAB) and publisher-side Console declarations. A successful build does not guarantee Google approval.
