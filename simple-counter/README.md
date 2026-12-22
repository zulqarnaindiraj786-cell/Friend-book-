# Number Counter (Android / Kotlin)

Number Counter is an offline tally tool for everyday tracking. Add its optional home-screen widget to glance at the active counter, increment it by its saved tap step, or open the app. Create up to 20 named counters, search and switch between them, start from hydration, steps, workout, reading, task, or Tasbeeh presets, give each its own quick tap steps or a custom value up to 1,000,000, pin favorites, and set counts directly. Track overall and daily targets; Tasbeeh counters show round progress and celebrate completed cycles (including 33-, 34-, and 100-count presets or a custom cycle). Review streaks, today/7-day totals, and a seven-day chart; inspect private on-device history and export activity to CSV. Undo and redo up to 20 actions per counter across restarts. Confirm resets, share a plain-text summary, or export/import JSON backups with Android's file picker. Optional haptics, selectable tap sounds, goal chimes, light/dark themes, and keep-screen-awake are available. The app requests no Android permissions; counts and settings stay on this device. See the [Privacy Policy](https://telegra.ph/Privacy-Policy-for-Number-Counter-12-17).

## Build a debug APK

From the repository root, with JDK 17 and Android SDK 36 installed:

```sh
./gradlew -p simple-counter :app:assembleDebug
```

APK output: `simple-counter/app/build/outputs/apk/debug/app-debug.apk`.

For Play Console readiness notes and the remaining publisher-side steps, see [PLAY_CONSOLE.md](PLAY_CONSOLE.md). The current application ID is `com.ztstudio.numbercounter`; confirm it is the desired permanent ID before the first Play upload. The debug APK is for device testing only. A Play release needs a signed Android App Bundle (AAB) and publisher-side Console declarations. A successful build does not guarantee Google approval.
