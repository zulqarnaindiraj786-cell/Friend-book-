# Number Counter — Play Console preparation

This checklist records what the app bundle/source currently supports. It does not represent Google approval.

## App implementation

- Target and compile SDK: API 36; min SDK: API 24.
- Requests no Android permissions. The launcher manifest is checked in CI for permissions.
- No account, ads, analytics SDK, network client, cloud sync, or database.
- Supports up to 20 named counters, quick-start presets for everyday tallies, locally saved counts, per-counter custom tap steps, counter renaming/color labels and pinning, direct count entry, optional goal progress, light/dark themes, optional haptic/sound feedback with selectable tap sounds and a goal-reached chime, an optional keep-screen-awake preference, reset confirmation, up to 20 persistent undo levels per counter, a per-counter local activity history with daily/7-day totals and user-initiated CSV export, user-initiated plain-text sharing of a counter summary, and local JSON backup/restore through Android's document picker. Counter values, goal targets, and haptics preferences stay in app-private on-device preferences and are never sent off-device.
- Privacy Policy opens from the app and is also hosted at: https://telegra.ph/Privacy-Policy-for-Number-Counter-12-17
- Confirm the policy contact email is monitored and keep the policy accurate if app behavior or included SDKs change.

## Complete these items in the Play Console

1. Use the same app identity and developer/contact details as the actual Play developer account. Confirm the application ID before the first upload; changing it after publication creates a different app.
2. Enter the public privacy-policy URL above in the Console's Privacy Policy field.
3. Complete Data safety accurately for the exact release artifact and all SDKs. With the current source and no bundled data-collecting SDKs, the expected declaration is no data collected or shared; re-check the merged release manifest and dependency list before submitting.
4. Complete the app-content declarations (including ads, target audience, content rating, app access, and any other Console prompts) truthfully for the publisher's intended audience and release.
5. Provide a store listing, required screenshots, support contact, and a high-resolution store icon. The launcher icon in this project is not a substitute for the separate store-listing icon or screenshots.
6. Build a release Android App Bundle (AAB), sign it with the publisher's upload key, and use Play App Signing as prompted by the Console. The CI debug APK is for device testing, not a Play release upload. The release workflow provides a signed APK for device installation, a signed AAB for Play, and the R8 `mapping.txt` deobfuscation file for crash/ANR diagnostics. The optional workflow `.github/workflows/simple-counter-signed-release.yml` builds a signed AAB after these repository Actions secrets are configured: `ANDROID_UPLOAD_KEYSTORE_BASE64` (base64 of the JKS `.jks` file), `ANDROID_KEYSTORE_PASSWORD`. Never commit the key or passwords.
7. Finish any testing or verification steps shown for the specific Play developer account. Requirements can vary by account and region.

A technically compliant app can still be rejected after review. Google makes the final decision; neither the app build nor this checklist guarantees acceptance.

## Signing troubleshooting

The signed-release workflow validates the JKS and alias before Gradle. If that check fails, verify the local keystore with `keytool -list -v -keystore number-counter-upload.jks -storetype JKS`, then update the corresponding Actions secrets. Do not paste keystore or password values into issues, logs, or chat.
