# Number Counter (Android / Kotlin)

Number Counter is an offline tally tool for everyday tracking. Create up to 20 named counters, start quickly from hydration, steps, workout, reading, or task presets, give each its own tap step (including custom values up to 1,000,000), pin favorites to the top, set a count directly, and track optional goals with progress indicators. Rename and color-code counters, review today/7-day change totals and the last 20 entries from a private on-device history, and export recent activity to CSV (up to 100 changes per counter), undo up to 20 actions per counter even after restarting, and confirm resets, share a plain-text summary, or export/import a JSON backup with Android's file picker when you choose. Optional haptic feedback, selectable soft/classic tap sounds, and a goal-reached chime make counting more responsive. Light/dark themes and feedback preferences are saved locally. An optional keep-screen-awake setting is available for long counting sessions and is off by default. The app requests no Android permissions; your counts and settings stay on this device. See the [Privacy Policy](https://telegra.ph/Privacy-Policy-for-Number-Counter-12-17).

## Build a debug APK

From the repository root, with JDK 17 and Android SDK 36 installed:

```sh
./gradlew -p simple-counter :app:assembleDebug
```

APK output: `simple-counter/app/build/outputs/apk/debug/app-debug.apk`.

For Play Console readiness notes and the remaining publisher-side steps, see [PLAY_CONSOLE.md](PLAY_CONSOLE.md). The current application ID is `com.ztstudio.numbercounter`; confirm it is the desired permanent ID before the first Play upload. The debug APK is for device testing only. A Play release needs a signed Android App Bundle (AAB) and publisher-side Console declarations. A successful build does not guarantee Google approval.
