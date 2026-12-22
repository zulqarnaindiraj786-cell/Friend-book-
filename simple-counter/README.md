# Number Counter (Android / Kotlin)

Number Counter is an offline tally tool for everyday tracking. Create up to 20 named counters, give each its own tap step (including custom values up to 1,000,000), and set optional goals with progress indicators. Rename counters, undo or confirm resets, and share a plain-text summary when you choose. Optional haptic feedback, selectable soft/classic tap sounds, and a goal-reached chime make counting more responsive. Light/dark themes and feedback preferences are saved locally. The app requests no Android permissions; your counts and settings stay on this device. See the [Privacy Policy](https://telegra.ph/Privacy-Policy-for-Number-Counter-12-17).

## Build a debug APK

From the repository root, with JDK 17 and Android SDK 36 installed:

```sh
./gradlew -p simple-counter :app:assembleDebug
```

APK output: `simple-counter/app/build/outputs/apk/debug/app-debug.apk`.

For Play Console readiness notes and the remaining publisher-side steps, see [PLAY_CONSOLE.md](PLAY_CONSOLE.md). The current application ID is `com.ztstudio.numbercounter`; confirm it is the desired permanent ID before the first Play upload. The debug APK is for device testing only. A Play release needs a signed Android App Bundle (AAB) and publisher-side Console declarations. A successful build does not guarantee Google approval.
