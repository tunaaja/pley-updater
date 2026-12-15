# Pley Updater (Android TV)

> This project was created with AI assistance (Mistral Vibe).

A single-activity Android TV app that keeps itself and
[Pley for Android](https://github.com/pley-media-server/pley)
(`com.formandelement.pley` / `com.pley.pley`) up to date straight from
GitHub releases — no PC, no adb, no server. Pley has no built-in updater;
this provides one.

## What happens when you open the icon

1. **Self-update first:** the newest `pley-paivitys-<version>.apk` release
   of this repo is compared to the installed version. If newer, a release
   notes screen appears (new version, changelog, **Install** / **Skip**).
   Install → one "Install" tap on the system dialog → reopen the icon.
2. **Pley:** the newest release containing `pley-android-<version>.apk` is
   compared to the installed Pley. Same notes screen, **Install** /
   **Skip**. Already up to date → short message, auto-close.

Android always requires one "Install" confirmation per update; a fully
silent install is impossible without root.

## Installing on a TV (one time)

1. On your phone, open this repo's **Releases** page and download the
   newest `pley-paivitys-<version>.apk`.
2. Install **Send Files to TV** on the phone and the TV; transfer the APK
   to the TV (on the TV: Send Files to TV → Receive).
3. On the TV, install a file manager (e.g. Files by Google or X-plore) and
   allow it to install unknown apps: Settings → Apps → Special app access
   → Install unknown apps → file manager → Allow. Open the transferred
   APK in the file manager → Install.
4. Open **Pley Updater** from the TV app list, allow "Install unknown apps"
   for it too (same settings screen), then reopen the icon.

After that the icon updates itself whenever you open it.

## Building

```bash
./build.sh    # -> pley-paivitys-<version>.apk
```

Works on x86_64 and arm64 (on Raspberry Pi 4 the SDK's aapt2/zipalign are
swapped for ARM64 builds from
[Commit451/android-arm-build-tools](https://github.com/Commit451/android-arm-build-tools)).
Installs the JDK and Android SDK on first run if missing. The version is
read from `AndroidManifest.xml`.

## Releasing (maintainers)

1. Bump `android:versionName` / `android:versionCode` in AndroidManifest.xml.
2. Commit and push to `main`.
3. `git tag v<version> && git push origin v<version>` — GitHub Actions
   builds the APK and publishes the release; the TV app picks it up on the
   next open.

## Security

- Public repo, no token needed anywhere; there are no secrets in the repo.
- `*.keystore` and the generated `src/fi/pleyupdate/Config.java` are
  gitignored.
- All releases are signed with the same key (`release.keystore`, passed to
  CI as the `KEYSTORE_BASE64` secret), so updates install over the
  existing app. Keep a backup of the keystore outside git.
